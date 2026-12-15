package com.garulf.lightstream

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.random.Random

internal val Mint = Color(0xff81f1df)
private val Violet = Color(0xff9f93ff)
private val Pink = Color(0xffff83b0)

@Composable
fun Mark(modifier: Modifier) = Canvas(modifier) {
    scale(size.width / 32f, size.height / 32f, Offset.Zero) {
        drawLine(Mint, Offset(9f, 9f), Offset(5f, 19f), 5f, StrokeCap.Round)
        drawLine(Violet, Offset(21f, 4f), Offset(11f, 28f), 5f, StrokeCap.Round)
        drawLine(Pink, Offset(27f, 12f), Offset(21f, 26f), 5f, StrokeCap.Round)
    }
}

@Composable
fun Room(modifier: Modifier, brightness: Float) = Canvas(modifier) {
    scale(size.width / 560f, size.height / 400f, Offset.Zero) {
        val lilac = Color(0xff7444ff)
        val coral = Color(0xffff3769)
        val gold = Color(0xffff8a2a)
        val blue = Color(0xff0f7cff)
        glow(181f, 185f, 214f, lilac, .65f * brightness)
        glow(380f, 176f, 215f, coral, .50f * brightness)
        glow(302f, 157f, 177f, gold, .6f * brightness)
        glow(96f, 236f, 120f, blue, .64f * brightness)
        glow(462f, 240f, 117f, coral, .55f * brightness)
        val black = Color(0xff040513)
        drawRect(Brush.verticalGradient(listOf(Color(0xaa0b0b17), Color.Transparent), 289f, 360f),
            Offset(0f, 289f), Size(560f, 80f))
        scale(1f, .19f, Offset(280f, 312f)) {
            glow(280f, 312f, 273f, Color.Black, .95f)
            glow(122f, 312f, 102f, blue, .55f * brightness)
            glow(431f, 312f, 102f, coral, .55f * brightness)
        }
        for ((x, direction) in listOf(151f to -1f, 405f to 1f)) {
            drawLine(black, Offset(x, 269f), Offset(x + direction * 20, 291f), 6f)
            drawLine(Color(0xff39364f), Offset(x, 266f), Offset(x + direction * 20, 289f), 1f)
        }
        drawRoundRect(Color(0xff4a3959), Offset(106f, 79f), Size(348f, 198f), CornerRadius(6f))
        drawRoundRect(black, Offset(106f, 80f), Size(348f, 198f), CornerRadius(6f))
        translate(110f, 84f) { landscape() }
        drawLine(Color(0xffafb3d6), Offset(276f, 276f), Offset(284f, 276f), 1f)
        for ((x, color) in listOf(77f to blue, 483f to coral)) {
            drawOval(black, Offset(x - 16f, 289f), Size(32f, 8f))
            drawRoundRect(black, Offset(x - 8f, 174f), Size(16f, 119f), CornerRadius(8f))
            scale(.46f, 1.75f, Offset(x, 231f)) { glow(x, 231f, 64f, color, brightness) }
            drawLine(color.copy(alpha = brightness), Offset(x, 180f), Offset(x, 284f), 10f, StrokeCap.Round)
            drawLine(Color.White.copy(alpha = .89f * brightness), Offset(x, 182f), Offset(x, 282f), 5.5f, StrokeCap.Round)
        }
    }
}

private fun DrawScope.glow(x: Float, y: Float, radius: Float, color: Color, alpha: Float) {
    val center = Offset(x, y)
    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = alpha), color.copy(alpha = 0f)), center, radius),
        radius, center)
}

private fun DrawScope.landscape() = clipRect(0f, 0f, 340f, 189f) {
    val sky = Brush.verticalGradient(
        0f to Color(0xff20195d), .35f to Color(0xff7a51d4), .72f to Color(0xfffa7496),
        1f to Color(0xffffba68), startY = 0f, endY = 119f,
    )
    drawRect(sky, size = Size(340f, 119f))
    glow(202f, 91f, 112f, Color(0xffff9436), .78f)
    val random = Random(42)
    repeat(52) {
        drawCircle(Color.White.copy(alpha = random.nextFloat() * .7f), random.nextFloat() * .7f,
            Offset(random.nextFloat() * 340, random.nextFloat() * 67))
    }
    drawCircle(Brush.verticalGradient(listOf(Color(0xfffffbc4), Color(0xffffce73)), 53f, 112f),
        32f, Offset(202f, 86f))
    fun ridge(tint: Long, vararg heights: Int) {
        val path = Path().apply {
            moveTo(0f, 120f)
            heights.forEachIndexed { i, y -> lineTo(i * 340f / heights.lastIndex, y.toFloat()) }
            lineTo(340f, 120f)
            close()
        }
        drawPath(path, Color(tint))
    }
    ridge(0xffbf5c90, 68, 79, 70, 88, 84, 97, 86, 98, 93, 103, 111, 100, 97, 80, 87, 67, 70, 54)
    ridge(0xff703f95, 41, 57, 62, 78, 75, 84, 89, 103, 102, 112, 118, 114, 108, 105, 96, 84, 86, 70, 58)
    ridge(0xff3c277b, 51, 67, 78, 82, 98, 99, 112, 117, 120, 120, 120, 120, 116, 110, 104, 93, 85, 68)
    drawRect(Brush.verticalGradient(listOf(Color(0xfff394ae), Color(0xff572784), Color(0xff15164c)),
        119f, 190f), Offset(0f, 119f), Size(340f, 71f))
    repeat(105) {
        val y = random.nextFloat() * 65
        val x = if (it % 2 == 0) 201 + (random.nextFloat() - .5f) * (y + 12) else random.nextFloat() * 340
        val color = if (it % 2 == 0) Color(0xffffdb8f) else Color(0xff44256c)
        drawLine(color.copy(alpha = .66f - y / 115f), Offset(x, 120 + y),
            Offset(x + random.nextFloat() * 19, 120 + y), .4f + random.nextFloat())
    }
    for (side in 0..1) {
        scale(if (side == 0) 1f else -1f, 1f, Offset(170f, 0f)) {
            val dark = Color(0xff100d3c)
            val edge = if (side == 0) 154f else 103f
            drawPath(Path().apply {
                moveTo(0f, 89f)
                lineTo(edge, 135f)
                lineTo(edge * .60f, 142f)
                lineTo(edge * .86f, 152f)
                lineTo(edge * .32f, 178f)
                lineTo(edge * .47f, 190f)
                lineTo(0f, 190f)
                close()
            }, dark)
            repeat(105) {
                val t = random.nextFloat()
                val x = t * edge
                val base = 93f + t * 43f
                val h = (1 - t) * (random.nextFloat() * 41f + 9f) + 2f
                drawPath(Path().apply {
                    moveTo(x - h / 6f, base)
                    lineTo(x, base - h)
                    lineTo(x + h / 6f, base)
                    close()
                }, dark)
            }
        }
    }
}
