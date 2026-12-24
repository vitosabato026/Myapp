package it.bollettinoallergie

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Avviso "parietaria alta": un controllo periodico (WorkManager, ogni 12 ore con rete)
 * calcola il livello per l'ultima località consultata nell'app e invia una notifica
 * quando diventa alto. Usa la località salvata, non il GPS, così non serve il
 * permesso di posizione in background.
 */
object Avvisi {
    private const val PREFERENZE = "avvisi"
    private const val CANALE = "parietaria"
    private const val LAVORO_PERIODICO = "controllo-parietaria"
    private const val LAVORO_IMMEDIATO = "controllo-parietaria-ora"
    private const val ID_NOTIFICA = 1
    private const val VALIDITA_STAZIONI_MS = 7 * 24 * 3600_000L
    val HOST_CONSENTITI = setOf("sdi.isprambiente.it")

    private fun preferenze(ctx: Context) = ctx.getSharedPreferences(PREFERENZE, Context.MODE_PRIVATE)

    fun attivi(ctx: Context) = preferenze(ctx).getBoolean("attivi", false)

    fun permessoNotifiche(ctx: Context): Boolean {
        val permesso = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return permesso && ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    fun stato(ctx: Context): String = JSONObject()
        .put("attivi", attivi(ctx))
        .put("permesso", permessoNotifiche(ctx))
        .put("luogo", preferenze(ctx).getString("nome", ""))
        .toString()

    fun imposta(ctx: Context, attivi: Boolean) {
        preferenze(ctx).edit().putBoolean("attivi", attivi).remove("chiave").apply()
        val wm = WorkManager.getInstance(ctx)
        if (!attivi) {
            wm.cancelUniqueWork(LAVORO_PERIODICO)
            wm.cancelUniqueWork(LAVORO_IMMEDIATO)
            return
        }
        val rete = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        wm.enqueueUniquePeriodicWork(LAVORO_PERIODICO, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ControlloParietaria>(12, TimeUnit.HOURS).setConstraints(rete).build())
        controllaOra(ctx)
    }

    /** Primo controllo subito, così l'avviso arriva anche se la parietaria è già alta. */
    private fun controllaOra(ctx: Context) {
        val rete = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(LAVORO_IMMEDIATO, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<ControlloParietaria>().setConstraints(rete).build())
    }

    /** Chiamata dall'interfaccia a ogni bollettino caricato: è la località che verrà controllata. */
    fun salvaLuogo(ctx: Context, lat: Double, lon: Double, quota: Double, nome: String, europa: Boolean) {
        val p = preferenze(ctx)
        val spostato = Parietaria.distanzaKm(lat, lon, p.getFloat("lat", 0f).toDouble(), p.getFloat("lon", 0f).toDouble()) > 5
        p.edit().putFloat("lat", lat.toFloat()).putFloat("lon", lon.toFloat()).putFloat("quota", quota.toFloat())
            .putString("nome", nome).putBoolean("europa", europa).putBoolean("luogo", true)
            .apply { if (spostato) remove("chiave") }.apply()
        if (spostato && attivi(ctx)) controllaOra(ctx)
    }

    /** Esegue il controllo; restituisce false se va ripetuto più tardi (rete non disponibile). */
    fun controlla(ctx: Context): Boolean {
        val p = preferenze(ctx)
        if (!p.getBoolean("attivi", false) || !p.getBoolean("luogo", false)) return true
        val lat = p.getFloat("lat", 0f).toDouble()
        val lon = p.getFloat("lon", 0f).toDouble()
        val voce = Voce.daCatalogo(JSONObject(ctx.assets.open("www/allergeni.json").bufferedReader().use { it.readText() }), "parietaria")
        val oggi = LocalDate.now()
        val misura = try {
            Parietaria.cercaMisura(voce, stazioni(ctx), lat, lon, oggi) { JSONObject(leggi(it)) }
        } catch (e: IOException) {
            return false
        }
        val v = Parietaria.valuta(voce, misura, lat, p.getFloat("quota", 0f).toDouble(), p.getBoolean("europa", true), oggi)
        if (Parietaria.daNotificare(p.getString("chiave", null), v) && v != null) {
            notifica(ctx, p.getString("nome", "").orEmpty(), v)
        }
        p.edit().putString("chiave", Parietaria.chiaveDaRicordare(v)).apply()
        return true
    }

    private fun stazioni(ctx: Context): List<Stazione> {
        val p = preferenze(ctx)
        val cache = p.getString("stazioni", null)
        if (cache != null && System.currentTimeMillis() - p.getLong("stazioniSalvate", 0) < VALIDITA_STAZIONI_MS) {
            val a = JSONArray(cache)
            return List(a.length()) { a.getJSONObject(it) }.map {
                Stazione(it.getInt("id"), it.getString("nome"), it.getDouble("lat"), it.getDouble("lon"))
            }
        }
        val stazioni = Parietaria.stazioniDaWfs(JSONObject(leggi(Parietaria.urlStazioni())))
        val json = JSONArray(stazioni.map {
            JSONObject().put("id", it.id).put("nome", it.nome).put("lat", it.latitudine).put("lon", it.longitudine)
        })
        p.edit().putString("stazioni", json.toString()).putLong("stazioniSalvate", System.currentTimeMillis()).apply()
        return stazioni
    }

    /** GET di un URL https verso gli host consentiti (anche per il ponte AndroidRete dell'interfaccia). */
    fun leggi(indirizzo: String): String {
        val url = URI(indirizzo).toURL()
        if (url.protocol != "https" || url.host !in HOST_CONSENTITI) throw IOException("Host non consentito")
        val connessione = url.openConnection() as HttpURLConnection
        connessione.connectTimeout = 15_000
        connessione.readTimeout = 30_000
        try {
            if (connessione.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connessione.responseCode}")
            }
            return connessione.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connessione.disconnect()
        }
    }

    fun testoNotifica(luogo: String, v: Valutazione): Pair<String, String> {
        val dove = if (luogo.isBlank()) "nella tua zona" else "a $luogo"
        val titolo = "Parietaria alta $dove"
        val m = v.misura
        val formato = DateTimeFormatter.ofPattern("d MMMM", Locale.ITALIAN)
        fun data(s: String) = LocalDate.parse(s).format(formato)
        val dettaglio = if (m != null) {
            "Media di ${"%.1f".format(Locale.ITALIAN, m.media)} granuli/m³ misurata a ${m.stazione} " +
                "(${m.distanzaKm.toInt()} km) dal ${data(m.dal)} al ${data(m.al)}."
        } else {
            "Stima dal calendario pollinico: è il periodo di massima fioritura."
        }
        return titolo to "$dettaglio Evita sforzi all'aperto, tieni chiuse le finestre e porta con te la terapia."
    }

    private fun notifica(ctx: Context, luogo: String, v: Valutazione) {
        if (!permessoNotifiche(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CANALE, "Parietaria alta", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "Avviso quando il polline di parietaria raggiunge il livello alto" })
        val apri = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        val (titolo, testo) = testoNotifica(luogo, v)
        val notifica = android.app.Notification.Builder(ctx, CANALE)
            .setSmallIcon(R.drawable.ic_notifica)
            .setContentTitle(titolo)
            .setContentText(testo)
            .setStyle(android.app.Notification.BigTextStyle().bigText(testo))
            .setContentIntent(apri)
            .setAutoCancel(true)
            .build()
        nm.notify(ID_NOTIFICA, notifica)
    }
}

class ControlloParietaria(ctx: Context, parametri: WorkerParameters) : Worker(ctx, parametri) {
    override fun doWork(): Result = when {
        Avvisi.controlla(applicationContext) -> Result.success()
        runAttemptCount < 3 -> Result.retry()
        else -> Result.success() // riprova al prossimo controllo periodico
    }
}
