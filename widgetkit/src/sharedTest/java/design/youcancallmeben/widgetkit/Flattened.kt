package design.youcancallmeben.widgetkit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF

/** Every bitmap of a drawing: what an update has to carry. */
val CardDrawing.all: List<CardLayer> get() = still + keys.flatten()

/**
 * The drawing of [layout] as one card-sized bitmap for each part, keys in their places. No card
 * puts a key with its own edge in a state that draws below that edge's part, so this looks the same.
 */
fun KeyArtwork.layers(layout: CardLayout): List<CardLayer> {
    val drawing = draw(layout)
    val card = drawing.still.first().bitmap
    val x = card.width / layout.card.width
    val y = card.height / layout.card.height
    return drawing.all.map { it.part }.distinct().sorted().map { part ->
        val bitmap = Bitmap.createBitmap(card.width, card.height, drawing.all.first { it.part == part }.bitmap.config!!)
        val canvas = Canvas(bitmap)
        drawing.still.filter { it.part == part }.forEach { canvas.drawBitmap(it.bitmap, 0f, 0f, null) }
        for ((placed, stack) in layout.keys.zip(drawing.keys)) {
            val at = placed.drawn
            stack.filter { it.part == part }.forEach {
                canvas.drawBitmap(it.bitmap, null, RectF(at.left * x, at.top * y, at.right * x, at.bottom * y), null)
            }
        }
        CardLayer(part, bitmap, drawing.all.first { it.part == part }.tint)
    }
}
