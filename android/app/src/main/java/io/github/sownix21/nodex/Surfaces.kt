package io.github.sownix21.nodex

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.util.Locale

val Ink = Color(BuildConfig.INK)
val Mint = Color(BuildConfig.MINT)
val Muted = Color(0xffa2b8be)
val Iris = Color(0xffabaaf4)
val Paper = Color(0xffedf5f4)
val Rim = Color.White.copy(alpha = .12f)
val SurfaceShape = RoundedCornerShape(26.dp)
private val glassFill =
    Brush.linearGradient(listOf(Color(0x263e787a), Color(0x0fc7dee3), Color(0x146f729e)))
private val glassEdge =
    Brush.linearGradient(
        listOf(Color(0x55cee8e3), Color(0x147ab0ae), Color(0x0dffffff), Color(0x37878caf))
    )

fun Modifier.glassShell(shape: Shape = SurfaceShape): Modifier =
    clip(shape).background(glassFill).border(1.dp, glassEdge, shape)

@Composable
fun Glass(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val panel =
        if (onClick == null) modifier.glassShell()
        else {
            val touch = remember { MutableInteractionSource() }
            val pressed by touch.collectIsPressedAsState()
            val scale =
                animateFloatAsState(
                    if (pressed) .985f else 1f,
                    tween(if (pressed) 80 else 130),
                    label = "Card press",
                )
            modifier
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                }
                .glassShell()
                .clickable(
                    interactionSource = touch,
                    indication = LocalIndication.current,
                    onClick = onClick,
                )
        }
    Column(
        panel.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
        content = content,
    )
}

@Composable
fun Ambient() {
    Spacer(
        Modifier.fillMaxSize().drawWithCache {
            val teal =
                Brush.radialGradient(
                    listOf(Color(BuildConfig.TEAL_GLOW), Color.Transparent),
                    Offset(size.width * .14f, -size.height * .06f),
                    size.maxDimension * .69f,
                )
            val iris =
                Brush.radialGradient(
                    listOf(Color(BuildConfig.IRIS_GLOW), Color.Transparent),
                    Offset(size.width * 1.05f, size.height * .68f),
                    size.maxDimension * .61f,
                )
            onDrawBehind {
                drawRect(Ink)
                drawRect(teal)
                drawRect(iris)
            }
        }
    )
}

@Composable
fun Glyph(icon: Mark, label: String?, tint: Color = Mint, size: Dp = 20.dp) {
    Icon(
        androidx.compose.ui.res.painterResource(icon.resource),
        label,
        Modifier.size(size),
        tint = tint,
    )
}

@Composable
fun IconTile(icon: Mark, tint: Color = Mint) {
    Box(
        Modifier.size(39.dp)
            .background(tint.copy(alpha = .09f), RoundedCornerShape(12.dp))
            .border(1.dp, tint.copy(alpha = .17f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(icon, null, tint)
    }
}

@Composable
fun SectionTitle(title: String, detail: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            title,
            color = Paper,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-.6).sp,
        )
        if (detail != null) Text(detail, color = Muted, fontSize = 12.sp)
    }
}

@Composable
fun Mono(text: String, color: Color = Muted) =
    Text(
        text,
        color = color,
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )

@Composable
fun DotStatus(label: String) {
    val color =
        when (label) {
            "Online" -> Mint
            "Connecting",
            "Reconnecting",
            "Verify identity" -> Color(0xffffcc83)
            "Offline" -> Color(0xfff5a39c)
            else -> Muted
        }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(label, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

fun pct(value: Float?) = value?.let { String.format(Locale.getDefault(), "%.1f%%", it) } ?: "—"

fun rate(value: Double?) =
    value?.let {
        if (it >= 1024) String.format(Locale.getDefault(), "%.1f MiB/s", it / 1024)
        else String.format(Locale.getDefault(), "%.1f KiB/s", it)
    } ?: "—"

@Composable
fun ChartLegend(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Mono(label)
    }
}

@Composable
fun ResourceMeter(label: String, value: Float?, tint: Color, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row {
            Text(label, Modifier.weight(1f), color = Muted, fontSize = 11.sp)
            Mono(pct(value))
        }
        val fraction =
            animateFloatAsState(
                ((value ?: 0f) / 100f).coerceIn(0f, 1f),
                tween(190),
                label = "Resource level",
            )
        Canvas(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)) {
            drawRect(Color.White.copy(alpha = .07f))
            if (value != null)
                drawRoundRect(
                    tint,
                    size =
                        androidx.compose.ui.geometry.Size(size.width * fraction.value, size.height),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
                )
        }
    }
}

@Composable
fun Lines(points: List<Sample>, network: Boolean = false) {
    if (points.size < 2) return
    val first = points.first().at
    val last = points.last().at
    val span = (last - first).coerceAtLeast(1)
    val ceiling =
        if (network)
            points.maxOf { maxOf(it.rxRate ?: 0.0, it.txRate ?: 0.0) }.toFloat().coerceAtLeast(1f)
        else 100f
    var selected by remember { mutableStateOf<Long?>(null) }
    val point = points.firstOrNull { it.at == selected }
    Column {
        Mono(if (network) rate(ceiling.toDouble()) else "100%")
        Canvas(
            Modifier.fillMaxWidth().height(if (network) 88.dp else 125.dp).pointerInput(
                first,
                last,
            ) {
                detectTapGestures { tap ->
                    val stamp = first + span * (tap.x / size.width).toDouble()
                    selected = points.minByOrNull { kotlin.math.abs(it.at - stamp) }?.at
                }
            }
        ) {
            for (i in 0..4) drawLine(
                Color.White.copy(alpha = .065f),
                Offset(0f, size.height * i / 4),
                Offset(size.width, size.height * i / 4),
            )
            fun trace(color: Color, get: (Sample) -> Float?) {
                val stroke = Path()
                val area = Path()
                var lastX: Float? = null
                fun finish() {
                    lastX?.let {
                        area.lineTo(it, size.height)
                        area.close()
                    }
                    lastX = null
                }
                for (s in points) {
                    val v = get(s)
                    if (v == null) {
                        finish()
                        continue
                    }
                    val x = size.width * (s.at - first) / span
                    val y = size.height * (1 - v.coerceIn(0f, ceiling) / ceiling)
                    if (lastX == null) {
                        stroke.moveTo(x, y)
                        area.moveTo(x, size.height)
                    } else stroke.lineTo(x, y)
                    area.lineTo(x, y)
                    lastX = x
                }
                finish()
                drawPath(
                    area,
                    Brush.verticalGradient(listOf(color.copy(alpha = .24f), Color.Transparent)),
                )
                drawPath(
                    stroke,
                    color,
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round),
                )
            }
            trace(Color(if (network) BuildConfig.RX else BuildConfig.CPU)) {
                if (network) it.rxRate?.toFloat() else it.cpu
            }
            trace(Color(if (network) BuildConfig.TX else BuildConfig.RAM)) {
                if (network) it.txRate?.toFloat() else it.ram
            }
            point?.let {
                val x = size.width * (it.at - first) / span
                drawLine(Paper.copy(alpha = .6f), Offset(x, 0f), Offset(x, size.height))
            }
        }
        Row {
            Mono("-" + span / 1000 + " s")
            Spacer(Modifier.weight(1f))
            Mono("Latest")
        }
        point?.let {
            val values =
                if (network) "RX " + rate(it.rxRate) + "    TX " + rate(it.txRate)
                else "CPU " + pct(it.cpu) + "    RAM " + pct(it.ram)
            Mono("-" + (last - it.at) / 1000 + " s    " + values, Mint)
        }
    }
}
