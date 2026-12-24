package it.bollettinoallergie

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Livello della parietaria per il controllo in background (vedi ControlloParietaria):
 * stessa logica di assets/www/pollnet.js e bollettino.js (e del pacchetto Python),
 * ridotta a un solo allergene. Nessuna dipendenza da Android, così è verificabile
 * con i test sulla JVM.
 */

data class Stazione(val id: Int, val nome: String, val latitudine: Double, val longitudine: Double)

data class Misura(
    val stazione: String, val distanzaKm: Double, val dal: String, val al: String,
    val media: Double, val picco: Double,
)

/** Voce del catalogo allergeni.json necessaria al calcolo. */
data class Voce(
    val id: String, val nome: String, val calendario: List<Double>,
    val particelle: List<Int>, val soglieMisura: List<Double>,
) {
    companion object {
        fun daCatalogo(json: JSONObject, id: String): Voce {
            val allergeni = json.getJSONArray("allergeni")
            for (i in 0 until allergeni.length()) {
                val a = allergeni.getJSONObject(i)
                if (a.getString("id") != id) continue
                val pollnet = a.getJSONObject("pollnet")
                return Voce(id, a.getString("nome"), numeri(a.getJSONArray("calendario")),
                    numeri(pollnet.getJSONArray("particelle")).map { it.toInt() },
                    numeri(pollnet.getJSONArray("soglie")))
            }
            throw IllegalArgumentException("Allergene $id non presente nel catalogo")
        }

        private fun numeri(a: JSONArray) = List(a.length()) { a.getDouble(it) }
    }
}

/** Livello calcolato: dalla misura della stazione POLLnet o, senza misura, dal calendario. */
data class Valutazione(val livello: String, val valore: Double, val misura: Misura?) {
    /** Identifica la situazione: una nuova settimana misurata è una novità, la stima no. */
    val chiave: String get() = if (misura != null) "misura:${misura.stazione}:${misura.al}" else "stima"
}

object Parietaria {
    const val WFS_URL = "https://sdi.isprambiente.it/geoserver/om/ows"
    const val DISTANZA_MAX_KM = 60.0
    const val ETA_MAX_GIORNI = 14L
    const val FINESTRA_GIORNI = 7
    const val VALORI_MINIMI = 3
    const val STAZIONI_DA_PROVARE = 3
    val PARTICELLE_TOTALI = listOf(1, 2)
    val SOGLIE_STAGIONALI = listOf(0.5, 1.5, 2.5)

    fun arrotonda(v: Double) = Math.round(v * 10) / 10.0

    fun livello(soglie: List<Double>, valore: Double) = when {
        valore >= soglie[2] -> "alto"
        valore >= soglie[1] -> "medio"
        valore >= soglie[0] -> "basso"
        else -> "assente"
    }

    // --- misure POLLnet ---

    fun distanzaKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = Math.PI / 180
        val h = sin((lat2 - lat1) * r / 2).let { it * it } +
            cos(lat1 * r) * cos(lat2 * r) * sin((lon2 - lon1) * r / 2).let { it * it }
        return 2 * 6371 * asin(sqrt(h))
    }

    fun stazioniDaWfs(json: JSONObject): List<Stazione> = proprieta(json).mapNotNull { p ->
        val lat = p.optString("LATITUDE").toDoubleOrNull()
        val lon = p.optString("LONGITUDE").toDoubleOrNull()
        if (lat == null || lon == null) null else Stazione(p.getInt("STAT_ID"), p.getString("STAT_NAME_I"), lat, lon)
    }

    fun stazioniVicine(stazioni: List<Stazione>, lat: Double, lon: Double): List<Pair<Stazione, Double>> =
        stazioni.map { it to distanzaKm(lat, lon, it.latitudine, it.longitudine) }
            .filter { it.second <= DISTANZA_MAX_KM }
            .sortedBy { it.second }

    fun proprieta(json: JSONObject): List<JSONObject> {
        val f = json.optJSONArray("features") ?: return emptyList()
        return List(f.length()) { f.getJSONObject(it).getJSONObject("properties") }
    }

    /** Media degli ultimi 7 giorni misurati della somma delle particelle; null se i dati non bastano. */
    fun misura(record: List<JSONObject>, particelle: List<Int>, stazione: Stazione, distanza: Double,
               oggi: LocalDate): Misura? {
        val perParticella = mutableMapOf<Int, MutableMap<LocalDate, Double?>>()
        val giorniMisurati = mutableSetOf<LocalDate>()
        for (r in record) {
            val giorno = r.optString("REMA_DATE").take(10).let { runCatching { LocalDate.parse(it) }.getOrNull() }
            if (giorno == null || giorno > oggi) continue // record con date future
            val valore = if (r.isNull("REMA_CONCENTRATION")) null else r.getDouble("REMA_CONCENTRATION")
            perParticella.getOrPut(r.getInt("PART_ID")) { mutableMapOf() }[giorno] = valore
            if (valore != null && valore != 0.0) giorniMisurati.add(giorno)
        }
        // un giorno con tutti i valori a zero, totali compresi, non è ancora stato analizzato
        val parti = particelle.map { p ->
            val valori = perParticella[p] ?: return null
            valori.mapValues { (g, v) -> if (g in giorniMisurati) v else null }
        }
        if (parti.isEmpty()) return null
        val singole = parti.map { serie(it, oggi) ?: return null }
        if (singole.size == 1) return singole[0].let { (dal, al, numeri) -> crea(stazione, distanza, dal, al, numeri) }
        // allergene composto da più particelle: somma giorno per giorno (come combina() in pollnet.js)
        val media = arrotonda(singole.sumOf { arrotonda(it.third.average()) })
        val picco = arrotonda(singole.sumOf { arrotonda(it.third.max()) })
        return Misura(stazione.nome, arrotonda(distanza), singole[0].first.toString(), singole[0].second.toString(), media, picco)
    }

    private fun serie(valori: Map<LocalDate, Double?>, oggi: LocalDate): Triple<LocalDate, LocalDate, List<Double>>? {
        val ultimo = valori.filterValues { it != null }.keys.maxOrNull() ?: return null
        if (ChronoUnit.DAYS.between(ultimo, oggi) > ETA_MAX_GIORNI) return null
        val dal = ultimo.minusDays((FINESTRA_GIORNI - 1).toLong())
        val numeri = (0 until FINESTRA_GIORNI).mapNotNull { valori[dal.plusDays(it.toLong())] }
        return if (numeri.size < VALORI_MINIMI) null else Triple(dal, ultimo, numeri)
    }

    private fun crea(s: Stazione, distanza: Double, dal: LocalDate, al: LocalDate, numeri: List<Double>) =
        Misura(s.nome, arrotonda(distanza), dal.toString(), al.toString(), arrotonda(numeri.average()), arrotonda(numeri.max()))

    fun urlWfs(tipo: String, filtro: String? = null, campi: String? = null): String {
        val parametri = linkedMapOf(
            "service" to "WFS", "version" to "2.0.0", "request" to "GetFeature",
            "typeName" to "om:$tipo", "outputFormat" to "application/json",
        )
        filtro?.let { parametri["cql_filter"] = it }
        campi?.let { parametri["propertyName"] = it }
        return WFS_URL + "?" + parametri.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
    }

    fun urlStazioni() = urlWfs("Stazioni_POLLnet")

    fun urlMisure(stazione: Stazione, particelle: List<Int>, oggi: LocalDate): String {
        val dal = oggi.minusDays(ETA_MAX_GIORNI + FINESTRA_GIORNI)
        val tutte = (particelle + PARTICELLE_TOTALI).distinct().sorted().joinToString(",")
        return urlWfs("Concentrazione_pollini_spore",
            "STAT_ID=${stazione.id} AND REMA_DATE>'$dal' AND REMA_DATE<='$oggi' AND PART_ID IN ($tutte)",
            "PART_ID,REMA_DATE,REMA_CONCENTRATION")
    }

    /**
     * Misura dalle stazioni più vicine (al massimo 3, entro 60 km). `scarica` restituisce il JSON
     * dell'URL e può lanciare IOException: in quel caso l'errore si propaga, così il controllo
     * viene ripetuto più tardi invece di ripiegare sulla stima.
     */
    fun cercaMisura(voce: Voce, stazioni: List<Stazione>, lat: Double, lon: Double, oggi: LocalDate,
                    scarica: (String) -> JSONObject): Misura? {
        for ((stazione, distanza) in stazioniVicine(stazioni, lat, lon).take(STAZIONI_DA_PROVARE)) {
            val record = proprieta(scarica(urlMisure(stazione, voce.particelle, oggi)))
            misura(record, voce.particelle, stazione, distanza, oggi)?.let { return it }
        }
        return null
    }

    // --- stima stagionale ---

    private val VERSO = listOf(0 to 1.0, 181 to 1.0, 227 to -1.0, 304 to -1.0, 335 to 1.0, 367 to 1.0)

    fun versoRitardo(giornoAnno: Int): Double {
        for (i in 1 until VERSO.size) {
            val (g0, v0) = VERSO[i - 1]
            val (g1, v1) = VERSO[i]
            if (giornoAnno <= g1) return v0 + (v1 - v0) * (giornoAnno - g0) / (g1 - g0)
        }
        return 1.0
    }

    /** Legge di Hopkins: ~4 giorni per grado di latitudine verso nord e ogni 122 m di quota. */
    fun ritardoFenologico(latitudine: Double, quota: Double) =
        min(60.0, max(-45.0, 4 * (latitudine - 43) + 4 * max(quota, 0.0) / 122))

    fun indiceStagionale(calendario: List<Double>, data: LocalDate, ritardo: Double): Double {
        val giorniAnno = if (data.year % 4 == 0) 366 else 365
        val doy = data.dayOfYear
        val g = ((doy - ritardo * versoRitardo(doy)) % giorniAnno + giorniAnno) % giorniAnno
        val posizione = (g - 15.2) / (giorniAnno / 12.0) // 0 = metà gennaio
        val i = floor(posizione).toLong()
        val f = posizione - i
        fun m(k: Long) = calendario[(((k % 12) + 12) % 12).toInt()]
        return arrotonda(m(i) * (1 - f) + m(i + 1) * f)
    }

    /** Livello finale: la misura se c'è, altrimenti la stima (solo dove vale, cioè in Europa). */
    fun valuta(voce: Voce, misura: Misura?, latitudine: Double, quota: Double, europa: Boolean,
               oggi: LocalDate): Valutazione? {
        if (misura != null) return Valutazione(livello(voce.soglieMisura, misura.media), misura.media, misura)
        if (!europa) return null
        val indice = indiceStagionale(voce.calendario, oggi, ritardoFenologico(latitudine, quota))
        return Valutazione(livello(SOGLIE_STAGIONALI, indice), indice, null)
    }

    /**
     * Va inviata una notifica? Solo quando il livello diventa alto o, se resta alto,
     * quando arriva una nuova settimana di misure. `chiavePrecedente` è la chiave
     * dell'ultima valutazione alta (null se l'ultima non era alta).
     */
    fun daNotificare(chiavePrecedente: String?, v: Valutazione?) =
        v != null && v.livello == "alto" && v.chiave != chiavePrecedente

    /** Chiave da ricordare per il prossimo controllo. */
    fun chiaveDaRicordare(v: Valutazione?) = v?.takeIf { it.livello == "alto" }?.chiave
}
