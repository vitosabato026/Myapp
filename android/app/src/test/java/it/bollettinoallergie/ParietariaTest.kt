package it.bollettinoallergie

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.time.LocalDate

/**
 * Il controllo in background deve dare gli stessi risultati dell'interfaccia (pollnet.js,
 * bollettino.js): i valori attesi sono calcolati da quel codice sull'istantanea reale di
 * POLLnet del 24/10/2026 (esempi/dati/pollnet_24ottobre.json).
 */
class ParietariaTest {
    private val radice = File(System.getProperty("esempi") ?: "../../esempi/dati")
    private val istantanea = JSONObject(File(radice, "pollnet_24ottobre.json").readText())
    private val oggi = LocalDate.parse(istantanea.getString("oggi"))
    private val voce = Voce.daCatalogo(
        JSONObject(File(radice, "../../bollettino_allergie/catalogo/allergeni.json").readText()), "parietaria")
    private val stazioni = istantanea.getJSONArray("stazioni").let { a ->
        List(a.length()) { a.getJSONObject(it) }.map {
            Stazione(it.getInt("id"), it.getString("nome"), it.getDouble("latitudine"), it.getDouble("longitudine"))
        }
    }

    private fun record(id: Int): List<JSONObject> {
        val a = istantanea.getJSONObject("record").optJSONArray(id.toString()) ?: JSONArray()
        return List(a.length()) { a.getJSONObject(it) }
    }

    /** Finto servizio WFS: risponde con i record dell'istantanea per la stazione richiesta. */
    private val richieste = mutableListOf<String>()
    private fun scarica(url: String): JSONObject {
        richieste += url
        val filtro = URLDecoder.decode(URI(url).rawQuery.split("&").first { it.startsWith("cql_filter=") }
            .removePrefix("cql_filter="), "UTF-8")
        val id = Regex("STAT_ID=(\\d+)").find(filtro)!!.groupValues[1].toInt()
        return JSONObject().put("features", JSONArray(record(id).map { JSONObject().put("properties", it) }))
    }

    private fun stazione(id: Int) = stazioni.first { it.id == id }

    @Test
    fun catalogo() {
        assertEquals(listOf(1362), voce.particelle)
        assertEquals(listOf(2.0, 20.0, 70.0), voce.soglieMisura)
        assertEquals(12, voce.calendario.size)
    }

    @Test
    fun misureComeNellInterfaccia() {
        val bolzano = Parietaria.misura(record(1), voce.particelle, stazione(1), 0.0, oggi)!!
        assertEquals(listOf("2026-10-11", "2026-10-17", 62.0, 89.0),
            listOf(bolzano.dal, bolzano.al, bolzano.media, bolzano.picco))
        val napoli = Parietaria.misura(record(131), voce.particelle, stazione(131), 0.0, oggi)!!
        assertEquals(7.6, napoli.media, 0.0)
        assertEquals(10.0, napoli.picco, 0.0)
        // Roma Tor Vergata ha solo giorni "segnaposto" con tutti i valori a zero
        assertNull(Parietaria.misura(record(195), voce.particelle, stazione(195), 0.0, oggi))
        // allergene composto (carpino = Carpinus + Ostrya)
        assertEquals(0.1, Parietaria.misura(record(1), listOf(1381, 1382), stazione(1), 0.0, oggi)!!.media, 0.0)
    }

    @Test
    fun misureVecchieODateFutureScartate() {
        assertNull(Parietaria.misura(record(1), voce.particelle, stazione(1), 0.0, oggi.plusDays(15)))
        // "oggi" prima dell'ultima misura: i record successivi sono ignorati
        val prima = Parietaria.misura(record(1), voce.particelle, stazione(1), 0.0, LocalDate.parse("2026-10-14"))!!
        assertEquals("2026-10-14", prima.al)
    }

    @Test
    fun cercaLaStazionePiuVicina() {
        val m = Parietaria.cercaMisura(voce, stazioni, 46.4983, 11.3548, oggi, ::scarica)!!
        assertEquals("Bolzano", m.stazione)
        assertTrue(m.distanzaKm < 2)
        val v = Parietaria.valuta(voce, m, 46.4983, 262.0, true, oggi)!!
        assertEquals("medio", v.livello)
        assertEquals("misura:Bolzano:2026-10-17", v.chiave)
        // URL uguale a quello dell'interfaccia (filtroStazione in pollnet.js)
        assertTrue(URLDecoder.decode(richieste.first(), "UTF-8").contains(
            "STAT_ID=1 AND REMA_DATE>'2026-10-03' AND REMA_DATE<='2026-10-24' AND PART_ID IN (1,2,1362)"))
    }

    @Test
    fun senzaMisureUsaLaStima() {
        // a Roma nessuna stazione entro 60 km ha dati validi: si prova al massimo con 3 stazioni
        assertNull(Parietaria.cercaMisura(voce, stazioni, 41.89, 12.49, oggi, ::scarica))
        assertTrue(richieste.size <= Parietaria.STAZIONI_DA_PROVARE)
        val v = Parietaria.valuta(voce, null, 41.89, 20.0, true, oggi)!!
        assertEquals("basso", v.livello)
        assertEquals("stima", v.chiave)
        // fuori dall'Europa la stima non vale
        assertNull(Parietaria.valuta(voce, null, 40.7, 0.0, false, oggi))
        // lontano da ogni stazione nessuna richiesta di rete
        richieste.clear()
        assertNull(Parietaria.cercaMisura(voce, stazioni, 52.52, 13.40, oggi, ::scarica))
        assertTrue(richieste.isEmpty())
    }

    @Test
    fun stimaStagionaleComeNellInterfaccia() {
        val casi = listOf(
            Triple("2026-04-15", 43.0 to 0.0, 3.0), Triple("2026-05-01", 46.5 to 262.0, 2.7),
            Triple("2026-10-24", 41.0 to 0.0, 1.0), Triple("2028-02-29", 38.0 to 500.0, 1.6),
            Triple("2026-12-31", 47.0 to 1500.0, 0.5), Triple("2026-01-01", 36.0 to 0.0, 0.5),
        )
        for ((data, luogo, atteso) in casi) {
            val ritardo = Parietaria.ritardoFenologico(luogo.first, luogo.second)
            assertEquals(data, atteso, Parietaria.indiceStagionale(voce.calendario, LocalDate.parse(data), ritardo), 1e-9)
        }
    }

    private fun alta(al: String?) = Valutazione("alto", 85.0,
        al?.let { Misura("Bolzano", 1.0, "2026-05-01", it, 85.0, 120.0) })

    @Test
    fun notificaSoloQuandoDiventaAltaOArrivanoNuoveMisure() {
        val prima = alta("2026-05-07")
        assertTrue(Parietaria.daNotificare(null, prima))
        val ricordata = Parietaria.chiaveDaRicordare(prima)
        assertFalse("stessa settimana: già notificata", Parietaria.daNotificare(ricordata, alta("2026-05-07")))
        assertTrue("nuova settimana ancora alta", Parietaria.daNotificare(ricordata, alta("2026-05-14")))
        // la stima resta alta per settimane: una sola notifica
        assertTrue(Parietaria.daNotificare(null, alta(null)))
        assertFalse(Parietaria.daNotificare(Parietaria.chiaveDaRicordare(alta(null)), alta(null)))
        // se scende, la chiave si azzera e il prossimo livello alto viene notificato
        val media = Valutazione("medio", 40.0, null)
        assertFalse(Parietaria.daNotificare(null, media))
        assertNull(Parietaria.chiaveDaRicordare(media))
        assertFalse(Parietaria.daNotificare(null, null))
    }

    @Test
    fun testoDellaNotifica() {
        val (titolo, testo) = Avvisi.testoNotifica("Bolzano", alta("2026-05-07"))
        assertEquals("Parietaria alta a Bolzano", titolo)
        assertTrue(testo, testo.startsWith("Media di 85,0 granuli/m³ misurata a Bolzano (1 km) dal 1 maggio al 7 maggio."))
        assertEquals("Parietaria alta nella tua zona", Avvisi.testoNotifica("", alta(null)).first)
        assertTrue(Avvisi.testoNotifica("", alta(null)).second.startsWith("Stima dal calendario"))
    }
}
