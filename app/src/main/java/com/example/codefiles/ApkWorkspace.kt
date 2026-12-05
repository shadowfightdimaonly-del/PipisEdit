package com.example.codefiles

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jf.baksmali.Baksmali
import org.jf.baksmali.BaksmaliOptions
import org.jf.dexlib2.Opcodes
import org.jf.dexlib2.dexbacked.DexBackedDexFile
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

private const val WORKSPACE_MAX_ENTRIES = 20_000
private const val WORKSPACE_MAX_EXPANDED_BYTES = 768L * 1024L * 1024L
private const val WORKSPACE_MAX_EDIT_BYTES = 2L * 1024L * 1024L

internal fun createApkWorkspace(
    context: Context,
    apkPath: String,
    projectLabel: String,
    onProgress: (String) -> Unit
): File {
    val apk = File(apkPath)
    require(apk.isFile) { "Исходный APK больше недоступен. Выбери его заново." }

    val safeLabel = projectLabel
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
        .trim('_', '.')
        .take(48)
        .ifBlank { "app" }
    val root = File(context.filesDir, "apk-workspaces")
    if (!root.exists()) require(root.mkdirs()) { "Не удалось создать каталог проектов." }
    val project = File(root, "${safeLabel}-${System.currentTimeMillis()}")
    require(project.mkdirs()) { "Не удалось создать папку проекта." }

    try {
        onProgress("Сохранение исходного APK…")
        val original = File(project, "original.apk")
        apk.inputStream().buffered().use { input ->
            original.outputStream().buffered().use { output -> input.copyTo(output, 64 * 1024) }
        }

        val filesDir = File(project, "files")
        require(filesDir.mkdirs()) { "Не удалось создать папку файлов." }
        onProgress("Распаковка файлов APK…")
        ZipFile(original).use { zip ->
            val entries = zip.entries()
            var count = 0
            var expanded = 0L
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                count++
                require(count <= WORKSPACE_MAX_ENTRIES) { "В архиве больше $WORKSPACE_MAX_ENTRIES записей." }
                val destination = File(filesDir, entry.name)
                val canonicalRoot = filesDir.canonicalFile
                val canonicalDestination = destination.canonicalFile
                require(canonicalDestination.path.startsWith(canonicalRoot.path + File.separator) ||
                    canonicalDestination == canonicalRoot) {
                    "В архиве обнаружен небезопасный путь: ${entry.name}"
                }
                if (entry.isDirectory) {
                    require(destination.mkdirs() || destination.isDirectory) { "Не удалось создать папку ${entry.name}" }
                    continue
                }
                if (entry.size > 0) {
                    expanded += entry.size
                    require(expanded <= WORKSPACE_MAX_EXPANDED_BYTES) {
                        "Распакованный размер превышает 768 МБ. Проект не создан, чтобы не забить память."
                    }
                }
                destination.parentFile?.let { parent ->
                    require(parent.mkdirs() || parent.isDirectory) { "Не удалось создать папку для ${entry.name}" }
                }
                zip.getInputStream(entry).use { input ->
                    destination.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var copied = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            copied += read
                            expanded += if (entry.size < 0) read else 0
                            require(expanded <= WORKSPACE_MAX_EXPANDED_BYTES) {
                                "Распакованный размер превышает 768 МБ."
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }

        val dexFiles = File(project, "files").walkTopDown()
            .filter { it.isFile && it.name.matches(Regex("classes(\\d*)\\.dex")) }
            .sortedBy { it.name }
            .toList()
        if (dexFiles.isNotEmpty()) {
            onProgress("Создание редактируемых Smali-файлов…")
            val smaliRoot = File(project, "smali")
            require(smaliRoot.mkdirs()) { "Не удалось создать папку Smali." }
            dexFiles.forEachIndexed { index, dexFile ->
                val target = if (index == 0) smaliRoot else File(smaliRoot, "dex_${index + 1}").apply { mkdirs() }
                dexFile.inputStream().buffered().use { input ->
                    val dex = DexBackedDexFile.fromInputStream(Opcodes.getDefault(), input)
                    Baksmali.disassembleDexFile(dex, target, 1, BaksmaliOptions())
                }
            }
        }

        File(project, "WORKSPACE_INFO.txt").writeText(
            "PipisEdit APK Workspace\n" +
                "Проект: $projectLabel\n" +
                "Исходный APK: original.apk\n" +
                "Распакованные файлы: files/\n" +
                "Smali (если DEX найден): smali/\n\n" +
                "Изменения в files/ и smali/ сохраняются в проекте.\n" +
                "Обратная сборка APK пока не реализована: этот проект не является готовым APK.\n",
            Charsets.UTF_8
        )
        return project
    } catch (e: Exception) {
        project.deleteRecursively()
        throw e
    }
}

private data class WorkspaceFile(val file: File, val relative: String)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ApkWorkspaceScreen(projectPath: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val project = remember(projectPath) { File(projectPath) }
    var selected by remember { mutableStateOf<WorkspaceFile?>(null) }
    var editorText by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                saving = true
                try {
                    withContext(Dispatchers.IO) { exportWorkspace(context, project, uri) }
                    status = "Проект экспортирован в ZIP."
                } catch (e: Exception) {
                    error = e.message ?: "Не удалось экспортировать проект."
                } finally {
                    saving = false
                }
            }
        }
    }

    val files = remember(projectPath, search, selected) {
        val q = search.trim().lowercase()
        project.walkTopDown()
            .filter { it.isFile && it.name != "original.apk" }
            .map { WorkspaceFile(it, it.relativeTo(project).invariantSeparatorsPath) }
            .filter { q.isBlank() || it.relative.lowercase().contains(q) }
            .take(10_000)
            .toList()
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Black,
        topBar = {
            TopAppBar(
                title = { Text(selected?.relative ?: "APK Workspace") },
                navigationIcon = {
                    IconButton(onClick = {
                        if (selected != null) {
                            selected = null
                            editorText = ""
                        } else onBack()
                    }) {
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
            if (selected == null) {
                Text(project.name, color = PurpleLight, style = MaterialTheme.typography.titleMedium)
                Text("Исходный APK сохранён отдельно. Редактируй файлы проекта — оригинал не меняется.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Поиск файлов") }
                )
                Button(
                    onClick = { exportLauncher.launch("${project.name}.zip") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null)
                    Text("  Экспортировать проект ZIP")
                }
                Text("Файлов: ${files.size}. Нажми на текстовый файл, чтобы открыть редактор.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(files, key = { it.relative }) { item ->
                        Column(
                            modifier = Modifier.fillMaxWidth().clickable {
                                try {
                                    require(item.file.length() <= WORKSPACE_MAX_EDIT_BYTES) {
                                        "Файл больше 2 МБ — встроенный редактор его не откроет."
                                    }
                                    val bytes = item.file.readBytes()
                                    require(bytes.none { it == 0.toByte() }) {
                                        "Похоже, это бинарный файл. Его нельзя редактировать как текст."
                                    }
                                    editorText = bytes.toString(Charsets.UTF_8)
                                    selected = item
                                    error = null
                                } catch (e: Exception) {
                                    error = e.message ?: "Не удалось открыть файл."
                                }
                            }.padding(vertical = 8.dp)
                        ) {
                            Text(item.relative, color = PurpleLight, maxLines = 2)
                            Text("${item.file.length()} байт", color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            } else {
                Text("Текстовый редактор • максимум 2 МБ на файл",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = editorText,
                    onValueChange = { editorText = it },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    minLines = 12,
                    label = { Text(selected!!.relative) }
                )
                Button(
                    onClick = {
                        val target = selected!!.file
                        scope.launch {
                            saving = true
                            try {
                                withContext(Dispatchers.IO) {
                                    require(target.canonicalPath.startsWith(project.canonicalPath + File.separator)) {
                                        "Недопустимый путь файла."
                                    }
                                    target.writeText(editorText, Charsets.UTF_8)
                                }
                                status = "Файл сохранён."
                            } catch (e: Exception) {
                                error = e.message ?: "Не удалось сохранить файл."
                            } finally {
                                saving = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving
                ) {
                    Icon(Icons.Filled.Save, contentDescription = null)
                    Text("  Сохранить изменения")
                }
            }
            if (status.isNotBlank()) Text(status, color = PurpleLight)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

private fun exportWorkspace(context: Context, project: File, uri: Uri) {
    context.contentResolver.openOutputStream(uri)?.buffered()?.use { raw ->
        ZipOutputStream(raw).use { zip ->
            project.walkTopDown().filter { it.isFile }.forEach { file ->
                val relative = file.relativeTo(project).invariantSeparatorsPath
                zip.putNextEntry(ZipEntry("${project.name}/$relative"))
                file.inputStream().buffered().use { it.copyTo(zip, 64 * 1024) }
                zip.closeEntry()
            }
        }
    } ?: error("Не удалось открыть файл для записи.")
}
