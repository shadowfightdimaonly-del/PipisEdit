package com.example.codefiles

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.core.content.FileProvider
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jf.baksmali.Baksmali
import org.jf.baksmali.BaksmaliOptions
import org.jf.dexlib2.Opcodes
import org.jf.dexlib2.dexbacked.DexBackedDexFile
import java.io.BufferedInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

private const val MAX_APK_BYTES = 512L * 1024L * 1024L
private const val MAX_DEX_BYTES = 96L * 1024L * 1024L
private const val MAX_TOTAL_DEX_BYTES = 192L * 1024L * 1024L
private const val MAX_ARCHIVE_ENTRIES = 20_000
private const val MAX_CLASSES_TO_KEEP = 10_000
private const val MAX_METHODS_TO_KEEP = 10_000

private data class ApkEntryInfo(val name: String, val size: Long, val kind: String)
private data class ApkClassInfo(
    val name: String,
    val methodCount: Int,
    val fieldCount: Int,
    val dexName: String
)
private data class InstalledApp(val info: ApplicationInfo, val label: String)

private fun getUserInstalledApps(context: Context): List<InstalledApp> {
    val excludedFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
    return context.packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
        .asSequence()
        .filter { app ->
            (app.flags and excludedFlags) == 0 && app.sourceDir.isNotBlank()
        }
        .map { app ->
            val label = try { app.loadLabel(context.packageManager).toString() }
            catch (_: Exception) { app.packageName }
            InstalledApp(app, label)
        }
        .sortedBy { it.label.lowercase() }
        .toList()
}

private data class ApkReport(
    val apkPath: String,
    val fileName: String,
    val totalSize: Long,
    val entries: List<ApkEntryInfo>,
    val dexNames: List<String>,
    val classes: List<ApkClassInfo>,
    val methodSummaries: List<String>,
    val totalClassCount: Long,
    val totalMethodCount: Long,
    val packageInfo: String,
    val manifestNote: String,
    val warnings: List<String>
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ApkAnalyzerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<ApkReport?>(null) }
    var busy by remember { mutableStateOf(false) }
    var busyText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showInstalled by remember { mutableStateOf(false) }
    var installedApps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var installedSearch by remember { mutableStateOf("") }
    var workspacePath by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(showInstalled) {
        if (showInstalled) {
            installedApps = withContext(Dispatchers.IO) { getUserInstalledApps(context) }
        }
    }

    val tabs = listOf("Обзор", "Файлы", "Классы", "Методы")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            busy = true
            busyText = "Копирование APK…"
            error = null
            val previousPath = report?.apkPath
            report = null
            search = ""
            selectedTab = 0
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        inspectApk(context, uri) { progress -> busyText = progress }
                    }
                    report = result
                    if (previousPath != null && previousPath != result.apkPath) {
                        withContext(Dispatchers.IO) { File(previousPath).delete() }
                    }
                } catch (e: Exception) {
                    error = e.message ?: "Не удалось прочитать APK"
                } finally {
                    busy = false
                    busyText = ""
                }
            }
        }
    }

    if (workspacePath != null) {
        ApkWorkspaceScreen(projectPath = workspacePath!!, onBack = { workspacePath = null })
        return
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Black,
        topBar = {
            TopAppBar(
                title = { Text("APK Analyzer") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                colors = barColors()
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    picker.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "*/*"))
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            ) {
                Icon(Icons.Filled.FolderOpen, contentDescription = null)
                Text("  Выбрать APK из файлов")
            }

            Button(
                onClick = {
                    showInstalled = !showInstalled
                    installedSearch = ""
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            ) {
                Icon(Icons.Filled.Android, contentDescription = null)
                Text(if (showInstalled) "  Скрыть установленные приложения" else "  Выбрать установленное приложение")
            }

            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = Purple)
                    Text("  ${busyText.ifBlank { "Анализируем архив…" }}", color = PurpleLight)
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            val data = report
            if (showInstalled) {
                OutlinedTextField(
                    value = installedSearch,
                    onValueChange = { installedSearch = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Поиск приложения") },
                    placeholder = { Text("Название или имя пакета") }
                )
                val q = installedSearch.trim().lowercase()
                val filteredApps = remember(installedApps, q) {
                    if (q.isBlank()) installedApps
                    else installedApps.filter {
                        it.label.lowercase().contains(q) || it.info.packageName.lowercase().contains(q)
                    }
                }
                Text(
                    "Найдено: ${filteredApps.size}. Системные приложения скрыты.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(filteredApps, key = { it.info.packageName }) { app ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !busy) {
                                    val source = File(app.info.sourceDir)
                                    if (!source.isFile) {
                                        error = "Не удалось получить APK установленного приложения."
                                    } else {
                                        busy = true
                                        busyText = "Копирование ${app.label}…"
                                        error = null
                                        showInstalled = false
                                        val previousPath = report?.apkPath
                                        report = null
                                        search = ""
                                        selectedTab = 0
                                        scope.launch {
                                            try {
                                                val uri = FileProvider.getUriForFile(
                                                    context,
                                                    context.packageName + ".files",
                                                    source
                                                )
                                                val result = withContext(Dispatchers.IO) {
                                                    inspectApk(context, uri) { progress -> busyText = progress }
                                                }
                                                report = result
                                                if (previousPath != null && previousPath != result.apkPath) {
                                                    withContext(Dispatchers.IO) { File(previousPath).delete() }
                                                }
                                            } catch (e: Exception) {
                                                error = e.message ?: "Не удалось прочитать APK приложения"
                                            } finally {
                                                busy = false
                                                busyText = ""
                                            }
                                        }
                                    }
                                }
                                .padding(vertical = 10.dp, horizontal = 4.dp)
                        ) {
                            Text(app.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                app.info.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            } else if (data == null) {
                if (!busy && error == null) {
                    Text(
                        "Выбери APK. Анализатор покажет сведения о приложении, структуру архива, DEX-классы и методы.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                ScrollableTabRow(
                    selectedTabIndex = selectedTab,
                    edgePadding = 0.dp,
                    containerColor = androidx.compose.ui.graphics.Color.Black,
                    contentColor = PurpleLight
                ) {
                    tabs.forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            text = { Text(title) }
                        )
                    }
                }

                if (selectedTab != 0) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Поиск") },
                        placeholder = { Text("Имя файла, класса или метода") }
                    )
                }

                when (selectedTab) {
                    0 -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            Card(colors = CardDefaults.cardColors(containerColor = PurpleDark)) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(data.fileName, style = MaterialTheme.typography.titleMedium)
                                    Text("Размер APK: ${formatSize(data.totalSize)}")
                                    Text("Файлов в архиве: ${data.entries.size}")
                                    Text("DEX-файлов: ${data.dexNames.size}")
                                    Text("Классов найдено: ${data.totalClassCount}")
                                    Text("Методов найдено: ${data.totalMethodCount}")
                                    Text(data.packageInfo, style = MaterialTheme.typography.bodySmall)
                                    Text(data.manifestNote, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        if (data.warnings.isNotEmpty()) {
                            item {
                                Card(colors = CardDefaults.cardColors(containerColor = PurpleDark)) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text("Предупреждения", color = PurpleLight, style = MaterialTheme.typography.titleSmall)
                                        data.warnings.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                                    }
                                }
                            }
                        }
                        item {
                            Button(
                                onClick = {
                                    busy = true
                                    busyText = "Создание APK Workspace…"
                                    error = null
                                    scope.launch {
                                        try {
                                            val project = withContext(Dispatchers.IO) {
                                                createApkWorkspace(context, data.apkPath, data.fileName) { progress ->
                                                    busyText = progress
                                                }
                                            }
                                            workspacePath = project.absolutePath
                                        } catch (e: Exception) {
                                            error = e.message ?: "Не удалось создать рабочий проект."
                                        } finally {
                                            busy = false
                                            busyText = ""
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy
                            ) { Text("Создать APK Workspace") }
                        }
                        if (data.dexNames.isNotEmpty()) {
                            item {
                                Button(
                                    onClick = {
                                        busy = true
                                        busyText = "Дизассемблирование DEX…"
                                        scope.launch {
                                            try {
                                                val output = withContext(Dispatchers.IO) { disassembleApk(data) }
                                                Toast.makeText(context, "Smali-архив создан: ${output.name}", Toast.LENGTH_LONG).show()
                                                openWithSystem(context, output)
                                            } catch (e: Exception) {
                                                error = e.message ?: "Ошибка дизассемблирования"
                                            } finally {
                                                busy = false
                                                busyText = ""
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !busy
                                ) { Text("Дизассемблировать DEX в Smali") }
                            }
                            item {
                                Text(
                                    "Smali — представление байткода, а не восстановленный исходный код Kotlin или Java.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        item {
                            Text(
                                "Для просмотра подробностей открой вкладки «Файлы», «Классы» или «Методы».",
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    1 -> {
                        val query = search.trim().lowercase()
                        val filtered = remember(data.entries, query) {
                            if (query.isBlank()) data.entries
                            else data.entries.filter { it.name.lowercase().contains(query) || it.kind.lowercase().contains(query) }
                        }
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item {
                                Text("Показано ${filtered.size} из ${data.entries.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            items(filtered, key = { it.name }) { entry ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Filled.Android, contentDescription = null, tint = Purple)
                                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                        Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(entry.kind, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(formatSize(entry.size), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }

                    2 -> {
                        val query = search.trim().lowercase()
                        val filtered = remember(data.classes, query) {
                            if (query.isBlank()) data.classes
                            else data.classes.filter { it.name.lowercase().contains(query) || it.dexName.lowercase().contains(query) }
                        }
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item {
                                Text(
                                    "Показано ${filtered.size} из ${data.totalClassCount}. Список ограничен первыми ${MAX_CLASSES_TO_KEEP}.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            items(filtered, key = { "${it.dexName}:${it.name}" }) { clazz ->
                                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                    Text(clazz.name, color = PurpleLight, fontSize = 13.sp)
                                    Text(
                                        "${clazz.dexName} • методов: ${clazz.methodCount} • полей: ${clazz.fieldCount}",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        val query = search.trim().lowercase()
                        val filtered = remember(data.methodSummaries, query) {
                            if (query.isBlank()) data.methodSummaries
                            else data.methodSummaries.filter { it.lowercase().contains(query) }
                        }
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item {
                                Text(
                                    "Показано ${filtered.size} из ${data.totalMethodCount}. Список ограничен первыми ${MAX_METHODS_TO_KEEP}.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            itemsIndexed(filtered, key = { index, method -> "$index:$method" }) { _, method ->
                                Text(method, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun inspectApk(
    context: Context,
    uri: Uri,
    onProgress: (String) -> Unit
): ApkReport {
    val displayName = queryDisplayName(context, uri)
    val temp = File.createTempFile("pipisedit-analysis-", ".apk", context.cacheDir)
    try {
        onProgress("Копирование APK…")
        context.contentResolver.openInputStream(uri).use { nullableInput ->
            val input = requireNotNull(nullableInput) { "Не удалось открыть выбранный файл" }
            temp.outputStream().buffered().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_APK_BYTES) {
                        "APK больше 512 МБ. Анализ остановлен, чтобы не заполнить память телефона."
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
        require(temp.length() >= 4L) { "Выбранный файл пустой или слишком маленький" }

        val entries = ArrayList<ApkEntryInfo>()
        val dexNames = ArrayList<String>()
        val warnings = ArrayList<String>()
        var manifestNote = "AndroidManifest.xml: не найден"
        var totalDexBytes = 0L

        onProgress("Чтение структуры APK…")
        ZipFile(temp).use { zip ->
            val totalEntries = zip.size()
            if (totalEntries > MAX_ARCHIVE_ENTRIES) {
                warnings.add("В архиве $totalEntries записей; показаны первые $MAX_ARCHIVE_ENTRIES.")
            }
            val enumeration = zip.entries()
            var processed = 0
            while (enumeration.hasMoreElements() && processed < MAX_ARCHIVE_ENTRIES) {
                val entry = enumeration.nextElement()
                processed++
                val name = entry.name
                val kind = when {
                    name == "AndroidManifest.xml" -> {
                        manifestNote = "AndroidManifest.xml найден. В APK он обычно хранится в бинарном AXML."
                        "Манифест"
                    }
                    name.startsWith("res/") -> "Ресурс"
                    name.startsWith("lib/") -> "Нативная библиотека"
                    name.startsWith("assets/") -> "Assets"
                    name.matches(Regex("classes(\\d*)\\.dex")) -> {
                        dexNames.add(name)
                        "DEX / байткод"
                    }
                    else -> "Файл"
                }
                entries.add(ApkEntryInfo(name, entry.size, kind))
            }

            val classes = ArrayList<ApkClassInfo>()
            val methods = ArrayList<String>()
            var totalClasses = 0L
            var totalMethods = 0L

            dexNames.forEachIndexed { dexIndex, dexName ->
                onProgress("Анализ DEX ${dexIndex + 1}/${dexNames.size}…")
                val dexEntry = zip.getEntry(dexName) ?: return@forEachIndexed
                if (dexEntry.size < 0L || dexEntry.size > MAX_DEX_BYTES) {
                    warnings.add("$dexName пропущен: размер неизвестен или превышает 96 МБ.")
                    return@forEachIndexed
                }
                if (totalDexBytes + dexEntry.size > MAX_TOTAL_DEX_BYTES) {
                    warnings.add("Дальнейший анализ DEX остановлен после лимита 192 МБ.")
                    return@forEachIndexed
                }
                totalDexBytes += dexEntry.size
                try {
                    BufferedInputStream(zip.getInputStream(dexEntry)).use { input ->
                        val dex = DexBackedDexFile.fromInputStream(Opcodes.getDefault(), input)
                        for (clazz in dex.classes) {
                            val className = clazz.type.removePrefix("L").removeSuffix(";").replace('/', '.')
                            var classMethodCount = 0
                            for (method in clazz.methods) {
                                classMethodCount++
                                totalMethods++
                                if (methods.size < MAX_METHODS_TO_KEEP) {
                                    methods.add("$className -> ${method.name}")
                                }
                            }
                            totalClasses++
                            if (classes.size < MAX_CLASSES_TO_KEEP) {
                                classes.add(
                                    ApkClassInfo(
                                        name = className,
                                        methodCount = classMethodCount,
                                        fieldCount = clazz.fields.count(),
                                        dexName = dexName
                                    )
                                )
                            }
                        }
                    }
                } catch (e: Exception) {
                    warnings.add("Не удалось разобрать $dexName: ${e.message ?: "неизвестная ошибка"}.")
                }
            }

            val packageArchive = context.packageManager.getPackageArchiveInfo(
                temp.absolutePath,
                PackageManager.GET_PERMISSIONS
            )
            val packageInfo = if (packageArchive != null) {
                val appInfo = packageArchive.applicationInfo
                val appLabel = try {
                    appInfo?.loadLabel(context.packageManager)?.toString()
                } catch (_: Exception) {
                    null
                }
                val requested = packageArchive.requestedPermissions?.joinToString(", ").orEmpty()
                buildString {
                    append("Приложение: ${appLabel?.takeIf { it.isNotBlank() } ?: "неизвестно"}\n")
                    append("Пакет: ${packageArchive.packageName}\n")
                    append("Версия: ${packageArchive.versionName ?: "не указана"}\n")
                    append("Version code: ${packageArchive.longVersionCode}\n")
                    append("Min SDK: ${appInfo?.minSdkVersion ?: "неизвестно"} • Target SDK: ${appInfo?.targetSdkVersion ?: "неизвестно"}\n")
                    append("Разрешения: ${requested.ifBlank { "не указаны" }}")
                }
            } else {
                warnings.add("Android PackageManager не смог прочитать сведения о приложении.")
                "Информация о пакете недоступна"
            }

            if (dexNames.isEmpty()) warnings.add("DEX-файлы не найдены.")
            if (classes.size < totalClasses) warnings.add("Список классов ограничен первыми $MAX_CLASSES_TO_KEEP.")
            if (methods.size < totalMethods) warnings.add("Список методов ограничен первыми $MAX_METHODS_TO_KEEP.")

            entries.sortBy { it.name }
            return ApkReport(
                apkPath = temp.absolutePath,
                fileName = displayName,
                totalSize = temp.length(),
                entries = entries,
                dexNames = dexNames,
                classes = classes,
                methodSummaries = methods,
                totalClassCount = totalClasses,
                totalMethodCount = totalMethods,
                packageInfo = packageInfo,
                manifestNote = manifestNote,
                warnings = warnings
            )
        }
    } catch (e: Exception) {
        temp.delete()
        throw e
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else null
        }
    return name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "selected.apk"
}

private fun disassembleApk(report: ApkReport): File {
    val apk = File(report.apkPath)
    require(apk.exists()) { "Выбранный APK больше недоступен. Выбери его ещё раз." }
    val outDir = File(apk.parentFile, "smali-output-${System.currentTimeMillis()}")
    require(outDir.mkdirs()) { "Не удалось создать временную папку для Smali" }

    try {
        ZipFile(apk).use { zip ->
            var totalDexBytes = 0L
            report.dexNames.forEachIndexed { index, name ->
                val entry = zip.getEntry(name) ?: return@forEachIndexed
                require(entry.size in 0..MAX_DEX_BYTES) { "$name превышает лимит 96 МБ." }
                totalDexBytes += entry.size
                require(totalDexBytes <= MAX_TOTAL_DEX_BYTES) { "Общий размер DEX превышает лимит 192 МБ." }

                BufferedInputStream(zip.getInputStream(entry)).use { input ->
                    val dex = DexBackedDexFile.fromInputStream(Opcodes.getDefault(), input)
                    val target = if (index == 0) outDir else File(outDir, "dex_${index + 1}").apply { mkdirs() }
                    Baksmali.disassembleDexFile(dex, target, 1, BaksmaliOptions())
                }
            }
        }

        val archive = File(apk.parentFile, "PipisEdit-smali-${System.currentTimeMillis()}.zip")
        ZipOutputStream(archive.outputStream().buffered()).use { output ->
            outDir.walkTopDown().filter { it.isFile }.forEach { file ->
                val relative = file.relativeTo(outDir).invariantSeparatorsPath
                output.putNextEntry(ZipEntry(relative))
                file.inputStream().buffered().use { it.copyTo(output, 64 * 1024) }
                output.closeEntry()
            }
        }
        return archive
    } finally {
        outDir.deleteRecursively()
    }
}
