package it.promozionepuglia.gironeb.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.browser.customtabs.CustomTabsIntent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import kotlinx.coroutines.delay
import it.promozionepuglia.gironeb.R
import it.promozionepuglia.gironeb.data.Match
import it.promozionepuglia.gironeb.data.ROME
import it.promozionepuglia.gironeb.data.Team
import it.promozionepuglia.gironeb.data.estimatedMinute
import it.promozionepuglia.gironeb.data.Teams
import it.promozionepuglia.gironeb.ui.theme.AppTheme
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Logo della squadra; per le squadre fuori anagrafica, un cerchio colorato con la sigla. */
@Composable
fun TeamBadge(team: Team, size: Dp = 24.dp) {
    val logo = teamLogo(team.key)
    if (logo != null) {
        Image(painterResource(logo), contentDescription = null, modifier = Modifier.size(size), contentScale = ContentScale.Fit)
        return
    }
    Box(
        modifier = Modifier.size(size).clip(CircleShape).background(Color(team.color)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            Teams.abbreviation(team),
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.34f).sp,
            maxLines = 1,
        )
    }
}

/** Loghi ufficiali, dalle pagine di livescore.calciowebpuglia.it. */
@DrawableRes
private fun teamLogo(key: String): Int? = when (key) {
    "ERC" -> R.drawable.logo_erc
    "ORI" -> R.drawable.logo_ori
    "LAT" -> R.drawable.logo_lat
    "GRO" -> R.drawable.logo_gro
    "GIN" -> R.drawable.logo_gin
    "TAV" -> R.drawable.logo_tav
    "TRI" -> R.drawable.logo_tri
    "TRE" -> R.drawable.logo_tre
    "MAT" -> R.drawable.logo_mat
    "SAV" -> R.drawable.logo_sav
    "RUF" -> R.drawable.logo_ruf
    "MAN" -> R.drawable.logo_man
    "LOC" -> R.drawable.logo_loc
    "SVI" -> R.drawable.logo_svi
    "LEV" -> R.drawable.logo_lev
    "MES" -> R.drawable.logo_mes
    else -> null
}

/**
 * Scheda arrotondata. [highlight] aggiunge in cima una sfumatura del colore d'accento,
 * per le schede principali (partita, squadra seguita, big match).
 */
@Composable
fun Card(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    highlight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = AppTheme.colors
    val background = if (highlight) {
        Brush.verticalGradient(0f to c.accent.copy(alpha = if (c.isDark) 0.16f else 0.10f), 0.7f to c.surface)
    } else {
        SolidColor(c.surface)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(background)
            .padding(padding),
        content = content,
    )
}

/** Titolo di sezione in maiuscolo spaziato, come nelle app sportive. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text.uppercase(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp, color = AppTheme.colors.text2, modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

/** Pillola rossa del minuto di gioco (o "LIVE" prima del fischio d'inizio). */
@Composable
fun LivePill(text: String) {
    val c = AppTheme.colors
    Text(
        text, color = c.live, style = AppTheme.score.copy(fontSize = 12.sp), maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(c.live.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** Quadratino V/N/P per il risultato visto da una squadra. */
@Composable
fun ResultChip(result: Char) {
    val c = AppTheme.colors
    val bg = when (result) { 'V' -> c.win; 'N' -> c.draw; else -> c.loss }
    Box(
        Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Text(result.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/** Ora corrente a Roma, aggiornata periodicamente per far avanzare il minuto delle partite in corso. */
@Composable
fun rememberNow(periodMillis: Long = 15_000): ZonedDateTime {
    val now by produceState(ZonedDateTime.now(ROME)) {
        while (true) {
            delay(periodMillis)
            value = ZonedDateTime.now(ROME)
        }
    }
    return now
}

/** Minuto stimato di una partita in corso, null prima del fischio d'inizio. */
@Composable
fun liveMinute(m: Match): String? = m.estimatedMinute(rememberNow())

/** "LIVE · 37'", oppure solo "LIVE" prima del fischio d'inizio. */
@Composable
fun liveLabel(m: Match): String {
    val minute = m.estimatedMinute(rememberNow())
    return if (minute == null) "LIVE" else "LIVE · $minute"
}

/** Apre un link in una Custom Tab, o nell'app esterna (Instagram/Facebook) se installata. */
fun openUrl(context: Context, url: String, preferExternalApp: Boolean = false) {
    val uri = url.toUri()
    if (preferExternalApp) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) { /* ripiega sulla Custom Tab */ }
    }
    try {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, uri)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private val italian = Locale.ITALIAN

/** "dom, 25/10/26 - 17:00" -> "Dom 25/10 · 17:00". */
fun formatKickoff(raw: String): String {
    val m = Regex("""(\w+),\s*(\d{2}/\d{2})/\d{2}\s*-\s*(\d{1,2}:\d{2})""").find(raw) ?: return raw
    val (day, date, time) = m.destructured
    return "${day.replaceFirstChar { it.titlecase(italian) }} $date · $time"
}

/** Orario della partita, es. "17:00". */
fun kickoffTime(raw: String): String = Regex("""\d{1,2}:\d{2}""").find(raw)?.value ?: "–"

/** Data di una notizia: "2 ore fa", "ieri", "19 ottobre". */
fun formatNewsDate(iso: String, now: LocalDateTime = LocalDateTime.now()): String {
    val date = runCatching { LocalDateTime.parse(iso) }.getOrNull() ?: return ""
    val minutes = Duration.between(date, now).toMinutes()
    return when {
        minutes < 1 -> "adesso"
        minutes < 60 -> "$minutes min fa"
        minutes < 24 * 60 -> "${minutes / 60} ore fa"
        date.toLocalDate() == now.toLocalDate().minusDays(1) -> "ieri"
        else -> date.format(DateTimeFormatter.ofPattern("d MMMM", italian))
    }
}

fun formatUpdated(millis: Long): String {
    val t = java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
    return "Aggiornato " + t.format(DateTimeFormatter.ofPattern("d MMM, HH:mm", italian))
}
