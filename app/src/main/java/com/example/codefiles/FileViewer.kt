package com.example.codefiles

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

// ---------- Настройки ----------

object Prefs {
    var fontSize by mutableIntStateOf(13)
    var wrap by mutableStateOf(true)

    fun load(context: Context) {
        val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        fontSize = p.getInt("fontSize", 13)
        wrap = p.getBoolean("wrap", true)
    }

    fun save(context: Context) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putInt("fontSize", fontSize)
            .putBoolean("wrap", wrap)
            .apply()
    }
}

// ---------- Проверка JSON ----------

private class JsonFail(val pos: Int, msg: String) : Exception(msg)

fun checkJson(text: String): String? {
    if (text.isBlank()) return null
    val s = text
    val n = s.length
    var i = 0

    fun fail(pos: Int, msg: String): Nothing = throw JsonFail(pos, msg)

    fun skip() {
        while (i < n) {
            val c = s[i]
            if (c == ' ' || c == '\n' || c == '\t' || c == '\r' || c == '\uFEFF') {
                i++
            } else if (c == '/' && i + 1 < n && s[i + 1] == '/') {
                while (i < n && s[i] != '\n') i++
            } else if (c == '/' && i + 1 < n && s[i + 1] == '*') {
                val j = s.indexOf("*/", i + 2)
                if (j < 0) fail(i, "комментарий не закрыт")
                i = j + 2
            } else break
        }
    }

    fun str() {
        val start = i
        i++
        while (i < n) {
            val c = s[i]
            if (c == '"') { i++; return }
            if (c == '\n') fail(start, "строка не закрыта кавычкой")
            if (c == '\\') i++
            i++
        }
        fail(start, "строка не закрыта кавычкой")
    }

    fun value(depth: Int) {
        if (depth > 200) fail(i, "слишком глубокая вложенность")
        skip()
        if (i >= n) fail(i, "неожиданный конец файла")
        val c = s[i]
        if (c == '{') {
            i++
            skip()
            if (i < n && s[i] == '}') { i++; return }
            while (true) {
                skip()
                if (i >= n) fail(i, "неожиданный конец файла")
                if (s[i] == '}') fail(i, "лишняя запятая перед '}'")
                if (s[i] != '"') fail(i, "ожидалось имя ключа в кавычках")
                str()
                skip()
                if (i >= n || s[i] != ':') fail(i, "ожидалось ':'")
                i++
                value(depth + 1)
                skip()
                if (i >= n) fail(i, "неожиданный конец файла")
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; return }
                fail(i, "ожидалась ',' или '}'")
            }
        } else if (c == '[') {
            i++
            skip()
            if (i < n && s[i] == ']') { i++; return }
            while (true) {
                skip()
                if (i >= n) fail(i, "неожиданный конец файла")
                if (s[i] == ']') fail(i, "лишняя запятая перед ']'")
                value(depth + 1)
                skip()
                if (i >= n) fail(i, "неожиданный конец файла")
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; return }
                fail(i, "ожидалась ',' или ']'")
            }
        } else if (c == '"') {
            str()
        } else if (c == '-' || c.isDigit()) {
            val st = i
            i++
            while (i < n && (s[i].isDigit() || s[i] == '.' || s[i] == 'e' || s[i] == 'E' || s[i] == '+' || s[i] == '-')) i++
            if (s.substring(st, i).toDoubleOrNull() == null) fail(st, "некорректное число")
        } else if (s.startsWith("true", i)) i += 4
        else if (s.startsWith("false", i)) i += 5
        else if (s.startsWith("null", i)) i += 4
        else fail(i, "неожиданный символ '$c'")
    }

    return try {
        value(0)
        skip()
        if (i < n) fail(i, "лишний текст после конца JSON")
        null
    } catch (e: JsonFail) {
        var line = 1
        var col = 1
        for (k in 0 until minOf(e.pos, n)) {
            if (s[k] == '\n') { line++; col = 1 } else col++
        }
        "строка $line, столбец $col: ${e.message}"
    } catch (e: StackOverflowError) {
        "слишком глубокая вложенность"
    }
}


/** Pretty-print/minify JSON objects and arrays without changing their data. */
private fun transformJsonText(source: String, pretty: Boolean): String {
    val trimmed = source.trim()
    val indent = if (pretty) 2 else 0
    return when {
        trimmed.startsWith("{") -> JSONObject(trimmed).toString(indent)
        trimmed.startsWith("[") -> JSONArray(trimmed).toString(indent)
        else -> throw JSONException("Ожидался JSON-объект или массив")
    }
}

// ---------- Подсветка ----------

private const val MAX_VIEW = 20L * 1024 * 1024
private const val MAX_EDIT = 400L * 1024

class Lang(
    val hash: Boolean,
    val slash: Boolean,
    val markup: Boolean,
    val firstWord: Boolean = false,
    val keyValue: Boolean = false
)

private val HASH_EXT = setOf(
    "py", "sh", "bash", "yml", "yaml", "toml", "rb", "properties", "gitignore",
    "conf", "ini", "cfg", "env"
)
private val SLASH_EXT = setOf(
    "kt", "kts", "java", "js", "ts", "tsx", "jsx", "c", "h", "cpp", "hpp", "cs",
    "go", "rs", "swift", "dart", "php", "gradle", "css", "scss", "json", "mcmeta"
)
private val MARKUP_EXT = setOf("xml", "html", "htm")

private val KEYWORDS = hashSetOf(
    "abstract", "as", "async", "await", "break", "case", "catch", "class", "const",
    "continue", "def", "default", "do", "else", "enum", "export", "extends", "false",
    "final", "finally", "for", "fun", "function", "if", "implements", "import", "in",
    "interface", "is", "lambda", "let", "new", "null", "None", "object", "override",
    "package", "private", "protected", "public", "return", "self", "static", "struct",
    "super", "switch", "this", "throw", "true", "True", "False", "try", "typeof", "val",
    "var", "void", "when", "while", "with", "yield", "from", "pass", "elif", "except",
    "lateinit", "suspend", "data", "sealed", "open", "internal", "namespace", "using"
)

private fun langFor(ext: String): Lang? = when {
    ext == "mcfunction" -> Lang(hash = true, slash = false, markup = false, firstWord = true)
    ext == "lang" -> Lang(hash = true, slash = false, markup = false, keyValue = true)
    ext in HASH_EXT -> Lang(hash = true, slash = false, markup = false)
    ext in SLASH_EXT -> Lang(hash = false, slash = true, markup = false)
    ext in MARKUP_EXT -> Lang(hash = false, slash = false, markup = true)
    else -> null
}

private fun colorOf(kind: Int): Color = when (kind) {
    1 -> Color(0xFF6A9955)
    2 -> Color(0xFFCE9178)
    3 -> Color(0xFFB5CEA8)
    else -> Color(0xFFC586C0)
}

private fun scanLine(
    s: String,
    lang: Lang,
    startInBlock: Boolean,
    emit: (Int, Int, Int) -> Unit
): Boolean {
    val n = s.length

    if (lang.keyValue) {
        if (s.trimStart().startsWith("#")) {
            if (n > 0) emit(0, n, 1)
            return false
        }
        val eq = s.indexOf('=')
        if (eq > 0) emit(0, eq, 4)
        val hashAt = s.indexOf('#', if (eq > 0) eq else 0)
        if (hashAt >= 0) emit(hashAt, n, 1)
        return false
    }

    val closer = if (lang.markup) "-->" else "*/"
    var i = 0
    if (startInBlock) {
        val j = s.indexOf(closer)
        if (j < 0) {
            if (n > 0) emit(0, n, 1)
            return true
        }
        emit(0, j + closer.length, 1)
        i = j + closer.length
    }
    if (lang.firstWord) {
        var k = 0
        while (k < n && (s[k] == ' ' || s[k] == '\t')) k++
        if (k < n && s[k] != '#') {
            var j = k
            while (j < n && s[j] != ' ' && s[j] != '\t') j++
            emit(k, j, 4)
            i = j
        }
    }
    while (i < n) {
        val c = s[i]
        if (lang.slash && c == '/' && i + 1 < n && s[i + 1] == '/') {
            emit(i, n, 1); return false
        }
        if (lang.slash && c == '/' && i + 1 < n && s[i + 1] == '*') {
            val j = s.indexOf("*/", i + 2)
            if (j < 0) { emit(i, n, 1); return true }
            emit(i, j + 2, 1); i = j + 2; continue
        }
        if (lang.markup && c == '<' && s.startsWith("<!--", i)) {
            val j = s.indexOf("-->", i + 4)
            if (j < 0) { emit(i, n, 1); return true }
            emit(i, j + 3, 1); i = j + 3; continue
        }
        if (lang.hash && c == '#') { emit(i, n, 1); return false }
        if (c == '"' || (c == '\'' && !lang.markup)) {
            var j = i + 1
            while (j < n && s[j] != c) {
                if (s[j] == '\\') j++
                j++
            }
            val end = minOf(j + 1, n)
            emit(i, end, 2); i = end; continue
        }
        if (c.isDigit()) {
            var j = i + 1
            while (j < n && (s[j].isLetterOrDigit() || s[j] == '.')) j++
            emit(i, j, 3); i = j; continue
        }
        if (c.isLetter() || c == '_') {
            var j = i + 1
            while (j < n && (s[j].isLetterOrDigit() || s[j] == '_')) j++
            if (!lang.markup && KEYWORDS.contains(s.substring(i, j))) emit(i, j, 4)
            i = j; continue
        }
        i++
    }
    return false
}

/** Документ с ленивым кешем готовых AnnotatedString на строку. */
class Doc(
    val text: String,
    private val starts: IntArray,
    private val inBlock: BooleanArray,
    private val lang: Lang?
) {
    val lineCount: Int get() = starts.size

    // LRU-подобный кеш: храним не больше 600 последних строк
    private val cache = HashMap<Int, AnnotatedString>()
    private val order = ArrayDeque<Int>()
    private val maxCache = 600

    fun sliceLine(i: Int): String {
        val s = starts[i]
        val e = if (i + 1 < starts.size) starts[i + 1] - 1 else text.length
        return text.substring(s, maxOf(s, e))
    }

    fun line(i: Int): AnnotatedString {
        cache[i]?.let { return it }
        val result = styledLine(this, i)
        cache[i] = result
        order.addLast(i)
        if (order.size > maxCache) {
            val old = order.removeFirst()
            if (old != i) cache.remove(old)
        }
        return result
    }

    fun inBlockAt(i: Int): Boolean = inBlock[i]
    fun langOrNull(): Lang? = lang
}

private fun styledLine(doc: Doc, i: Int): AnnotatedString {
    var line = doc.sliceLine(i)
    if (line.length > 3000) line = line.substring(0, 3000) + " …"
    val lang = doc.langOrNull() ?: return AnnotatedString(line)
    return buildAnnotatedString {
        append(line)
        scanLine(line, lang, doc.inBlockAt(i)) { s, e, k ->
            addStyle(SpanStyle(color = colorOf(k)), s, minOf(e, line.length))
        }
    }
}

private fun loadDoc(file: File): Pair<Doc?, String?> {
    if (file.length() > MAX_VIEW) return Pair(null, "Файл больше 20 МБ, он слишком большой для просмотра.")
    return try {
        val bytes = file.readBytes()
        val head = minOf(bytes.size, 2000)
        var binary = false
        for (i in 0 until head) {
            if (bytes[i].toInt() == 0) { binary = true; break }
        }
        if (binary) {
            Pair(null, "Это бинарный файл, показать его нельзя.")
        } else {
            val text = String(bytes, Charsets.UTF_8)
            Pair(buildDoc(text, file.extension.lowercase()), null)
        }
    } catch (e: Throwable) {
        Pair(null, "Не удалось прочитать файл.")
    }
}

fun buildDoc(raw: String, ext: String): Doc {
    val text = if (raw.indexOf('\r') >= 0) raw.replace("\r\n", "\n") else raw
    val lang = langFor(ext)
    var count = 1
    for (ch in text) if (ch == '\n') count++
    val starts = IntArray(count)
    var k = 1
    for (i in text.indices) {
        if (text[i] == '\n') { starts[k] = i + 1; k++ }
    }
    val inBlock = BooleanArray(count)
    if (lang != null) {
        var state = false
        for (l in 0 until count) {
            inBlock[l] = state
            state = scanLine(sliceRaw(text, starts, l), lang, state) { _, _, _ -> }
        }
    }
    return Doc(text, starts, inBlock, lang)
}

private fun sliceRaw(text: String, starts: IntArray, i: Int): String {
    val s = starts[i]
    val e = if (i + 1 < starts.size) starts[i + 1] - 1 else text.length
    return text.substring(s, maxOf(s, e))
}

// ---------- Экран ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileViewer(
    file: File,
    onBack: () -> Unit,
    editable: Boolean = true,
    onSave: (suspend (String) -> Boolean)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = remember(file) { file.extension.lowercase() }
    val isHui = ext == "hui"
    val isJson = ext == "json" || ext == "mcmeta"
    var doc by remember(file) { mutableStateOf<Doc?>(null) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    var editing by remember(file) { mutableStateOf(false) }
    var editText by remember(file) { mutableStateOf("") }
    var askDiscard by remember(file) { mutableStateOf(false) }
    var askSaveBad by remember(file) { mutableStateOf(false) }
    var jsonError by remember(file) { mutableStateOf<String?>(null) }
    var huiPassword by remember(file) { mutableStateOf<String?>(null) }
    var passwordInput by remember(file) { mutableStateOf("") }
    var huiError by remember(file) { mutableStateOf<String?>(null) }
    var decryptedTemp by remember(file) { mutableStateOf<File?>(null) }

    DisposableEffect(file) {
        onDispose { decryptedTemp?.let { runCatching { it.delete() } } }
    }

    LaunchedEffect(file) {
        if (!isHui) {
            val result = withContext(Dispatchers.IO) { loadDoc(file) }
            doc = result.first
            error = result.second
        }
    }

    LaunchedEffect(file, doc, editing, editText) {
        val src = if (editing) editText else doc?.text
        if (src != null && isJson) {
            if (editing) delay(400)
            jsonError = withContext(Dispatchers.Default) { checkJson(src) }
        } else jsonError = null
    }

    val loaded = doc
    val dirty = editing && loaded != null && editText != loaded.text

    fun requestBack() {
        if (dirty) askDiscard = true
        else if (editing) editing = false
        else onBack()
    }

    suspend fun save() {
        val saved = withContext(Dispatchers.IO) {
            try {
                if (isHui) {
                    val password = huiPassword ?: throw IllegalStateException("Пароль не задан")
                    val temp = File(file.parentFile, file.name + ".tmp")
                    val backup = File(file.parentFile, file.name + ".bak")
                    PipisHuiCrypto.encryptToFile(editText.toByteArray(Charsets.UTF_8), temp, password)
                    if (backup.exists()) backup.delete()
                    if (!file.renameTo(backup)) {
                        temp.delete()
                        throw IllegalStateException("Не удалось подготовить замену .hui")
                    }
                    if (!temp.renameTo(file)) {
                        backup.renameTo(file)
                        temp.delete()
                        throw IllegalStateException("Не удалось сохранить .hui")
                    }
                    backup.delete()
                    true
                } else {
                    onSave?.invoke(editText) ?: run { file.writeText(editText); true }
                }
            } catch (e: Exception) { false }
        }
        if (saved) {
            doc = buildDoc(editText, ext)
            editing = false
            Toast.makeText(context, "Сохранено", Toast.LENGTH_SHORT).show()
        } else Toast.makeText(context, "Не удалось сохранить", Toast.LENGTH_LONG).show()
    }

    suspend fun trySave() {
        val err = if (isJson) checkJson(editText) else null
        if (err != null) { jsonError = err; askSaveBad = true } else save()
    }

    BackHandler { requestBack() }

    if (isHui && doc == null) {
        AlertDialog(
            onDismissRequest = onBack,
            title = { Text("Открыть файл .hui") },
            text = {
                Column {
                    Text("Введите пароль от Pipis Crypt.")
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it; huiError = null },
                        singleLine = true,
                        label = { Text("Пароль") }
                    )
                    huiError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = passwordInput.isNotEmpty(),
                    onClick = {
                        val candidate = passwordInput
                        passwordInput = ""
                        scope.launch {
                            try {
                                val plain = withContext(Dispatchers.IO) {
                                    PipisHuiCrypto.decryptFile(file, candidate)
                                }
                                val temp = withContext(Dispatchers.IO) {
                                    File.createTempFile("pipis-hui-", ".txt", context.cacheDir).apply {
                                        writeBytes(plain)
                                    }
                                }
                                decryptedTemp?.delete()
                                decryptedTemp = temp
                                huiPassword = candidate
                                val result = withContext(Dispatchers.IO) { loadDoc(temp) }
                                doc = result.first
                                error = result.second
                                if (result.first == null) huiError = result.second
                            } catch (e: Exception) {
                                huiError = "Неверный пароль или файл повреждён."
                            }
                        }
                    }
                ) { Text("Открыть") }
            },
            dismissButton = { TextButton(onClick = onBack) { Text("Отмена") } }
        )
    }

    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                title = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { requestBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                colors = barColors()
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val tight = PaddingValues(horizontal = 10.dp)
                if (isJson && loaded != null) {
                    TextButton(
                        onClick = {
                            val source = if (editing) editText else loaded.text
                            if (source.length > 2 * 1024 * 1024) {
                                Toast.makeText(context, "JSON больше 2 МБ — форматирование отключено", Toast.LENGTH_LONG).show()
                            } else {
                                scope.launch {
                                    try {
                                        val transformed = withContext(Dispatchers.Default) {
                                            transformJsonText(source, pretty = true)
                                        }
                                        editText = transformed
                                        editing = true
                                        Toast.makeText(context, "JSON отформатирован. Нажми «Сохранить».", Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "Ошибка JSON: ${e.message ?: "не удалось разобрать"}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        },
                        contentPadding = tight
                    ) { Text("Формат") }
                    if (editing) {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    try {
                                        val transformed = withContext(Dispatchers.Default) {
                                            transformJsonText(editText, pretty = false)
                                        }
                                        editText = transformed
                                        Toast.makeText(context, "JSON сжат. Нажми «Сохранить».", Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "Ошибка JSON: ${e.message ?: "не удалось разобрать"}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            contentPadding = tight
                        ) { Text("Сжать") }
                    }
                }
                TextButton(
                    onClick = {
                        if (Prefs.fontSize > 8) { Prefs.fontSize -= 1; Prefs.save(context) }
                    },
                    contentPadding = tight
                ) { Text("A−") }
                Text("${Prefs.fontSize}", color = PurpleLight)
                TextButton(
                    onClick = {
                        if (Prefs.fontSize < 28) { Prefs.fontSize += 1; Prefs.save(context) }
                    },
                    contentPadding = tight
                ) { Text("A+") }
                TextButton(
                    onClick = { Prefs.wrap = !Prefs.wrap; Prefs.save(context) },
                    contentPadding = tight
                ) {
                    Text("Перенос", color = if (Prefs.wrap) Purple else Color.Gray)
                }
                Spacer(modifier = Modifier.weight(1f))
                if (editable && loaded != null) {
                    if (editing) {
                        TextButton(onClick = { scope.launch { trySave() } }, contentPadding = tight) { Text("Сохранить") }
                    } else {
                        TextButton(
                            onClick = {
                                if (file.length() > MAX_EDIT) {
                                    Toast.makeText(
                                        context,
                                        "Файл больше 400 КБ, править его в приложении нельзя",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } else {
                                    editText = loaded.text
                                    editing = true
                                }
                            },
                            contentPadding = tight
                        ) { Text("Править") }
                    }
                }
            }

            if (isJson && loaded != null) {
                val je = jsonError
                Text(
                    text = if (je == null) "✓ JSON корректен" else "⚠ $je",
                    color = if (je == null) Color(0xFF6AD07A) else Color(0xFFFF6B6B),
                    fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
                )
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val err = error
                if (err != null) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) { Text(err) }
                } else if (loaded == null) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) { CircularProgressIndicator(color = Purple) }
                } else if (editing) {
                    Editor(text = editText, ext = ext, onChange = { editText = it })
                } else {
                    CodeList(loaded)
                }
            }
        }
    }

    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text("Выйти без сохранения?") },
            text = { Text("Изменения в файле будут потеряны.") },
            confirmButton = {
                TextButton(onClick = {
                    askDiscard = false
                    editing = false
                }) { Text("Выйти") }
            },
            dismissButton = { TextButton(onClick = { askDiscard = false }) { Text("Остаться") } }
        )
    }

    if (askSaveBad) {
        AlertDialog(
            onDismissRequest = { askSaveBad = false },
            title = { Text("В JSON есть ошибка") },
            text = { Text(jsonError ?: "") },
            confirmButton = {
                TextButton(onClick = {
                    askSaveBad = false
                    scope.launch { save() }
                }) { Text("Сохранить всё равно") }
            },
            dismissButton = { TextButton(onClick = { askSaveBad = false }) { Text("Исправить") } }
        )
    }
}

/**
 * Оптимизированный список строк:
 *  - key и contentType для LazyColumn → стабильный переиспользуемый рендер
 *  - фиксированная высота строки → нет перемеров при скролле
 *  - line() внутри Doc с кешем → нет повторной подсветки при скролле туда-сюда
 */
@Composable
private fun CodeList(doc: Doc) {
    val size = Prefs.fontSize
    val wrap = Prefs.wrap
    val digits = doc.lineCount.toString().length
    val hScroll = rememberScrollState()
    val lineHeight = (size * 1.35f).sp

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .then(if (wrap) Modifier else Modifier.horizontalScroll(hScroll)),
        contentPadding = PaddingValues(vertical = 4.dp)
    ) {
        items(
            count = doc.lineCount,
            key = { it },
            contentType = { 0 }
        ) { i ->
            val line = remember(doc, i) { doc.line(i) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((size * 1.35f).dp)
            ) {
                Text(
                    text = (i + 1).toString().padStart(digits),
                    fontFamily = FontFamily.Monospace,
                    fontSize = size.sp,
                    lineHeight = lineHeight,
                    color = Color(0xFF7C6A99),
                    maxLines = 1,
                    modifier = Modifier.padding(start = 8.dp, end = 10.dp)
                )
                Text(
                    text = line,
                    fontFamily = FontFamily.Monospace,
                    fontSize = size.sp,
                    lineHeight = lineHeight,
                    maxLines = 1,
                    softWrap = wrap,
                    modifier = if (wrap) Modifier.weight(1f).padding(end = 8.dp)
                    else Modifier.padding(end = 16.dp)
                )
            }
        }
    }
}

/** Редактор без тяжёлой подсветки — подсветка только в просмотре. */
@Composable
private fun Editor(text: String, ext: String, onChange: (String) -> Unit) {
    val size = Prefs.fontSize
    val wrap = Prefs.wrap
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(vScroll)
            .then(if (wrap) Modifier else Modifier.horizontalScroll(hScroll))
            .padding(8.dp)
    ) {
        BasicTextField(
            value = text,
            onValueChange = onChange,
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = size.sp,
                lineHeight = (size * 1.35f).sp,
                color = Color(0xFFEDE0FF)
            ),
            cursorBrush = SolidColor(Purple),
            modifier = (if (wrap) Modifier.fillMaxWidth() else Modifier).heightIn(min = 300.dp)
        )
    }
}