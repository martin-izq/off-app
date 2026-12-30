package app.getoff

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// Copia de seguridad: un archivo de texto con todo lo guardado, también el id, para seguir siendo la misma persona en otro celu.
// Una línea por dato: tipo, nombre y valor, separados por tabs.

private const val HEADER = "off backup 1"
private const val MAX_BYTES = 10_000_000

private fun esc(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t").replace(",", "\\c")
private fun unesc(s: String) = Regex("""\\(.)""").replace(s) { m ->
    when (m.groupValues[1]) { "n" -> "\n"; "r" -> "\r"; "t" -> "\t"; "c" -> ","; else -> "\\" }
}

fun encodeBackup(date: LocalDate, data: Map<String, Any>): String = (listOf("$HEADER\t$date") + data.toSortedMap().mapNotNull { (k, v) ->
    when (v) {
        is Boolean -> "b\t${esc(k)}\t$v"
        is Int -> "i\t${esc(k)}\t$v"
        is String -> "s\t${esc(k)}\t${esc(v)}"
        is Set<*> -> "l\t${esc(k)}\t${v.joinToString(",") { esc(it as String) }}"
        else -> null
    }
}).joinToString("\n", postfix = "\n")

/** Null si no es una copia de off o está dañada. */
fun decodeBackup(text: String): Pair<LocalDate, Map<String, Any>>? = runCatching {
    val lines = text.lines().filter { it.isNotEmpty() }
    val (head, date) = lines.first().split("\t")
    require(head == HEADER)
    LocalDate.parse(date) to lines.drop(1).associate { l ->
        val (type, k, v) = l.split("\t").also { require(it.size == 3) }
        unesc(k) to when (type) {
            "b" -> v.toBooleanStrict()
            "i" -> v.toInt()
            "s" -> unesc(v)
            "l" -> if (v.isEmpty()) emptySet() else v.split(",").map(::unesc).toSet()
            else -> error(type)
        }
    }
}.getOrNull()

/** Lee el archivo y lo prueba aparte: una copia dañada no puede dejar la app sin abrir. */
private fun readBackup(ctx: Context, uri: Uri) = runCatching {
    val bytes = ctx.contentResolver.openInputStream(uri)!!.use { s ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); require(out.size() <= MAX_BYTES) }
        out.toByteArray()
    }
    val backup = decodeBackup(bytes.decodeToString())!!
    val trial = Store(ctx, "restore")
    try { trial.replace(backup.second); trial.check() } finally { ctx.deleteSharedPreferences("restore") }
    backup
}.getOrNull()

private suspend fun restore(ctx: Context, data: Map<String, Any>) = dayLock.withLock {
    val store = Store(ctx)
    val today = LocalDate.now()
    store.replace(data)
    store.restoredOn = today
    store.restoredDay = store.load(today)
    // Lo que quedó abierto en el otro celu ya no se puede volver a leer.
    store.days().filter { !it.closed && it.date.isBefore(today) }.forEach { store.save(it.copy(closed = true)) }
}

/** La pantalla de la app: adentro de una hoja, el contexto es el de la hoja y viene envuelto. */
private fun Context.activity(): android.app.Activity? = generateSequence(this) { (it as? android.content.ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? android.app.Activity }

/** Elegir dónde guardar la copia y guardarla. */
@Composable
internal fun saveBackup(): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var said by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(encodeBackup(LocalDate.now(), Store(ctx).export()).toByteArray()) }
                }.isSuccess
            }
            said = if (ok) t("Copia guardada.", "Backup saved.") else t("No se pudo guardar la copia.", "Couldn't save the backup.")
        }
    }
    said?.let { Said(it) { said = null } }
    return { pick.launch("off-${LocalDate.now()}.txt") }
}

/** Elegir una copia, confirmar y reemplazar todo. La app se vuelve a abrir con lo restaurado. */
@Composable
internal fun restoreBackup(): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<Pair<LocalDate, Map<String, Any>>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            found = withContext(Dispatchers.IO) { readBackup(ctx, uri) }
            failed = found == null
        }
    }
    if (failed) Said(t("Ese archivo no es una copia de off.", "That file isn't an off backup.")) { failed = false }
    found?.let { (date, data) ->
        val day = date.label(t("d 'de' MMMM", "MMMM d"))
        Confirm(t("¿Restaurar la copia del $day?", "Restore the backup from $day?"), t("Reemplaza todo lo que hay en este celu.", "It replaces everything on this phone."),
            t("Restaurar", "Restore"), onYes = {
                found = null
                scope.launch {
                    withContext(Dispatchers.IO) { restore(ctx, data) }
                    ctx.activity()?.recreate()
                }
            }) { found = null }
    }
    return { pick.launch(arrayOf("*/*")) }
}

@Composable
private fun Said(text: String, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    containerColor = SheetBg,
    text = { Text(text, color = Sand, fontFamily = Geist, fontSize = 17.sp, lineHeight = 23.sp) },
    confirmButton = { TextButton(onClose) { Text(t("Listo", "Done"), color = Sand, fontFamily = Geist, fontWeight = FontWeight.SemiBold) } },
)
