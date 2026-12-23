package com.openpitchai.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

enum class ItemKind { EXERCISE, SESSION }

/** One entry of the start-screen "Recent" list. Exactly one of [exercise] / [session] is set. */
data class RecentItem(
    val kind: ItemKind,
    val id: String,
    val modified: Long,
    val exercise: Exercise? = null,
    val session: Session? = null
) {
    val title: String get() = exercise?.displayTitle ?: session?.displayTitle ?: "Untitled"
}

/** Local, account-free storage: one .openpitchai JSON file per exercise/session in the app's files dir. */
class LibraryStore(private val root: File) {
    constructor(context: Context) : this(context.applicationContext.filesDir)

    private val exerciseDir = File(root, "exercises").apply { mkdirs() }
    private val sessionDir = File(root, "sessions").apply { mkdirs() }

    private fun fileFor(kind: ItemKind, id: String) =
        File(if (kind == ItemKind.EXERCISE) exerciseDir else sessionDir, "${id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }}.openpitchai")

    private fun write(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
    }

    fun save(exercise: Exercise) {
        if (HelpSamples.isSample(exercise.id)) return   // a "Try it" sample is never stored, so it can never sync
        write(fileFor(ItemKind.EXERCISE, exercise.id), Codec.encode(exercise.stripSync()))
        listener?.onSaved(ItemKind.EXERCISE, exercise.id)
    }
    fun save(session: Session) {
        write(fileFor(ItemKind.SESSION, session.id), Codec.encode(session.stripSync()))
        listener?.onSaved(ItemKind.SESSION, session.id)
    }

    /**
     * Writes an item that came from sync: no change hook (it must not echo back), and the file's modified time is
     * the item's sync time, so "newest wins" compares like with like.
     */
    fun saveFromSync(exercise: Exercise?, session: Session?, modifiedMs: Long) {
        val (kind, id, text) = if (session != null) Triple(ItemKind.SESSION, session.id, Codec.encode(session.stripSync()))
            else Triple(ItemKind.EXERCISE, exercise!!.id, Codec.encode(exercise.stripSync()))
        val f = fileFor(kind, id)
        write(f, text)
        if (modifiedMs > 0) f.setLastModified(modifiedMs)
    }

    fun deleteFromSync(kind: ItemKind, id: String) { fileFor(kind, id).delete() }

    fun modifiedMs(kind: ItemKind, id: String): Long = fileFor(kind, id).lastModified()

    fun loadExercise(id: String): Exercise? = runCatching { Codec.decodeExercise(fileFor(ItemKind.EXERCISE, id).readText()) }.getOrNull()
    fun loadSession(id: String): Session? = runCatching { Codec.decodeSession(fileFor(ItemKind.SESSION, id).readText()) }.getOrNull()

    fun delete(kind: ItemKind, id: String) {
        fileFor(kind, id).delete()
        listener?.onDeleted(kind, id)
    }

    /** Every item, newest first (for linking a new device). */
    fun all(): List<RecentItem> = recent(Int.MAX_VALUE)

    /** Sync listens here for the coach's own saves and deletes. */
    interface Listener {
        fun onSaved(kind: ItemKind, id: String)
        fun onDeleted(kind: ItemKind, id: String)
    }

    companion object {
        @Volatile var listener: Listener? = null
    }

    /** Newest first. Unreadable files are skipped rather than crashing the start screen. */
    fun recent(limit: Int = 30): List<RecentItem> {
        val files = (exerciseDir.listFiles().orEmpty().map { ItemKind.EXERCISE to it } +
            sessionDir.listFiles().orEmpty().map { ItemKind.SESSION to it })
            .filter { it.second.name.endsWith(".openpitchai") }
            .sortedByDescending { it.second.lastModified() }
            .take(limit)
        return files.mapNotNull { (kind, f) ->
            runCatching {
                val file = Codec.decode(f.readText())
                when (kind) {
                    ItemKind.EXERCISE -> file.exercise?.let { RecentItem(kind, it.id, f.lastModified(), exercise = it) }
                    ItemKind.SESSION -> file.session?.let { RecentItem(kind, it.id, f.lastModified(), session = it) }
                }
            }.getOrNull()
        }
    }
}

object StorageAndExport {

    /** Total equipment per type across the session, for the packing list. */
    fun calculateEquipmentPackingList(session: Session): Map<EquipmentType, Int> =
        session.exercises.flatMap { it.graphic.equipment }.groupingBy { it.type }.eachCount()

    fun packingSummary(session: Session): String {
        val counts = calculateEquipmentPackingList(session)
        if (counts.isEmpty()) return ""
        return counts.entries.sortedBy { it.key.ordinal }.joinToString("  ") { "${it.value} ${it.key.label.lowercase()}" }
    }

    /** Daylight-coloured PNG of a graphic (always daylight, regardless of the on-screen theme). */
    fun renderPng(graphic: Graphic, widthPx: Int = 1600): Bitmap {
        val layout = PitchLayout.of(graphic)
        val aspect = ((layout.right - layout.left) + 2 * ViewTransform.MARGIN) / ((layout.bottom - layout.top) + 2 * ViewTransform.MARGIN)
        val h = (widthPx / aspect).toInt().coerceAtLeast(200)
        val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
        PitchRenderer(widthPx / 400f).drawStatic(Canvas(bmp), graphic, widthPx.toFloat(), h.toFloat(), night = false)
        return bmp
    }

    fun exportStoryboardPng(session: Session): Bitmap {
        val w = 1080; val cardH = 1000
        val bmp = Bitmap.createBitmap(w, 360 + session.exercises.size.coerceAtLeast(1) * (cardH + 40), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.parseColor("#F8FAFC"))
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F172A"); textSize = 64f; isFakeBoldText = true }
        c.drawText(session.displayTitle, 48f, 110f, ink)
        ink.textSize = 36f; ink.isFakeBoldText = false; ink.color = Color.parseColor("#475569")
        val meta = listOfNotNull(session.ageGroup, session.targetDurationMinutes?.let { "$it min" }, session.date).joinToString("  |  ")
        if (meta.isNotEmpty()) c.drawText(meta, 48f, 170f, ink)
        val gear = packingSummary(session)
        if (gear.isNotEmpty()) c.drawText("Gear: $gear".take(60), 48f, 230f, ink)
        var y = 300f
        session.exercises.forEachIndexed { i, ex ->
            ink.textSize = 44f; ink.isFakeBoldText = true; ink.color = Color.parseColor("#0F172A")
            c.drawText("${i + 1}. ${ex.displayTitle}${ex.durationMinutes?.let { "  ($it min)" } ?: ""}", 48f, y + 44f, ink)
            val png = renderPng(ex.graphic, w - 96)
            c.drawBitmap(png, 48f, y + 72f, null)
            y += png.height + 150f
            png.recycle()
        }
        return Bitmap.createBitmap(bmp, 0, 0, w, y.toInt().coerceAtMost(bmp.height))
    }

    fun exportPdfPacket(context: Context, session: Session): File {
        val pdf = PdfDocument()
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 20f; isFakeBoldText = true }
        val pages = session.exercises.ifEmpty { listOf(null) }
        pages.forEachIndexed { i, ex ->
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
            val c = page.canvas
            ink.textSize = 22f; ink.isFakeBoldText = true
            c.drawText(if (i == 0) session.displayTitle else "${session.displayTitle} (cont.)", 40f, 50f, ink)
            ink.textSize = 14f; ink.isFakeBoldText = false
            if (ex == null) {
                c.drawText("No exercises yet.", 40f, 90f, ink)
            } else {
                c.drawText("${i + 1}. ${ex.displayTitle}${ex.durationMinutes?.let { " - $it min" } ?: ""}", 40f, 82f, ink)
                val png = renderPng(ex.graphic, 1000)
                val dst = android.graphics.RectF(40f, 100f, 555f, 100f + 515f * png.height / png.width)
                c.drawBitmap(png, null, dst, null)
                var y = dst.bottom + 28f
                listOfNotNull(ex.setupNotes, ex.rulesAndScoring).forEach { c.drawText(it.take(90), 40f, y, ink); y += 20f }
                ex.coachingPoints.take(6).forEach { c.drawText("- ${it.take(88)}", 40f, y, ink); y += 20f }
                png.recycle()
            }
            pdf.finishPage(page)
        }
        val file = File(context.cacheDir, "${safeName(session.displayTitle)}.pdf")
        FileOutputStream(file).use { pdf.writeTo(it) }
        pdf.close()
        return file
    }

    fun safeName(title: String) = title.trim().replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_').ifEmpty { "openpitchai" }.take(48)

    // ---- sharing (no accounts, no watermarks) ----

    fun shareExerciseFile(context: Context, exercise: Exercise) =
        shareFile(context, File(context.cacheDir, "${safeName(exercise.displayTitle)}.openpitchai").also { it.writeText(Codec.encode(exercise.stripSync(), prettyPrint = true)) }, "application/json")

    fun shareSessionFile(context: Context, session: Session) =
        shareFile(context, File(context.cacheDir, "${safeName(session.displayTitle)}.openpitchai").also { it.writeText(Codec.encode(session.stripSync(), prettyPrint = true)) }, "application/json")

    fun shareExercisePng(context: Context, exercise: Exercise) {
        val file = File(context.cacheDir, "${safeName(exercise.displayTitle)}.png")
        val bmp = renderPng(exercise.graphic)
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        shareFile(context, file, "image/png")
    }

    fun shareSessionStoryboard(context: Context, session: Session) {
        val file = File(context.cacheDir, "${safeName(session.displayTitle)}_storyboard.png")
        val bmp = exportStoryboardPng(session)
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        shareFile(context, file, "image/png")
    }

    fun shareSessionPdf(context: Context, session: Session) = shareFile(context, exportPdfPacket(context, session), "application/pdf")

    private fun shareFile(context: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        SupportNote.arm()  // the gentle "Support Future Stars" note may follow, once the coach is back (Support.kt)
    }
}
