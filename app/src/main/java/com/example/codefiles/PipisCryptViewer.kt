package com.example.codefiles

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

@Composable
fun PipisCryptViewer(file: File, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var password by remember(file) { mutableStateOf("") }
    var decrypted by remember(file) { mutableStateOf<File?>(null) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    var busy by remember(file) { mutableStateOf(false) }

    DisposableEffect(file) {
        onDispose { decrypted?.let { runCatching { it.delete() } } }
    }

    if (decrypted == null) {
        BackHandler { onBack() }
        AlertDialog(
            onDismissRequest = onBack,
            title = { Text("Открыть .pipiscrypt") },
            text = {
                Column {
                    Text("Введите пароль Pipis Crypt. Архив будет расшифрован во временное хранилище приложения.")
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; error = null },
                        singleLine = true,
                        label = { Text("Пароль") }
                    )
                    error?.let { Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = password.isNotEmpty() && !busy, onClick = {
                    val candidate = password
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val temp = withContext(Dispatchers.IO) {
                                PipisCryptCrypto.decryptToTemp(file, context.cacheDir, candidate)
                            }
                            val validZip = withContext(Dispatchers.IO) {
                                runCatching { ZipFile(temp).use { it.entries().hasMoreElements() } }.getOrDefault(false)
                            }
                            if (!validZip) {
                                temp.delete()
                                throw IllegalArgumentException("Файл расшифрован, но это не ZIP-архив.")
                            }
                            decrypted = temp
                            password = ""
                        } catch (e: Exception) {
                            error = e.message ?: "Не удалось расшифровать архив."
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(if (busy) "Расшифровка…" else "Открыть") }
            },
            dismissButton = { TextButton(onClick = onBack) { Text("Отмена") } }
        )
    } else {
        ArchiveViewer(archive = decrypted!!, onBack = onBack)
    }
}
