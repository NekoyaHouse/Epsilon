package com.github.epsilon.gui.screen.accounts

import com.github.epsilon.Constants
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal object NativeFileDialog {
    private const val TIMEOUT_MINUTES = 5L

    fun choosePng(title: String): File? {
        val os = System.getProperty("os.name").lowercase()
        return runCatching {
            when {
                os.contains("win") -> chooseWindows(title)
                os.contains("mac") -> chooseMac(title)
                else -> chooseLinux(title)
            }
        }.onFailure {
            Constants.LOGGER.warn("Failed to open native file dialog", it)
        }.getOrNull()
    }

    private fun chooseWindows(title: String): File? {
        val output = Files.createTempFile("epsilon-file-dialog", ".txt")
        val script = Files.createTempFile("epsilon-file-dialog", ".ps1")
        try {
            val target = output.toAbsolutePath().toString().replace("'", "''")
            val prompt = title.replace("\r", " ").replace("\n", " ").replace("'", "''")
            val content = """
                Add-Type -AssemblyName System.Windows.Forms
                Add-Type -AssemblyName System.Drawing
                ${'$'}dialog = New-Object System.Windows.Forms.OpenFileDialog
                ${'$'}dialog.Title = '$prompt'
                ${'$'}dialog.Filter = 'PNG|*.png'
                ${'$'}dialog.CheckFileExists = ${'$'}true
                ${'$'}dialog.RestoreDirectory = ${'$'}true
                ${'$'}owner = New-Object System.Windows.Forms.Form
                ${'$'}owner.TopMost = ${'$'}true
                ${'$'}owner.ShowInTaskbar = ${'$'}false
                ${'$'}owner.Opacity = 0
                ${'$'}owner.StartPosition = 'CenterScreen'
                ${'$'}owner.Size = New-Object System.Drawing.Size(1, 1)
                ${'$'}owner.Show()
                ${'$'}result = ${'$'}dialog.ShowDialog(${'$'}owner)
                ${'$'}owner.Close()
                if (${'$'}result -eq [System.Windows.Forms.DialogResult]::OK) {
                    [System.IO.File]::WriteAllText('$target', ${'$'}dialog.FileName, (New-Object System.Text.UTF8Encoding(${'$'}false)))
                }
            """.trimIndent()
            script.toFile().writeText("\uFEFF" + content, Charsets.UTF_8)
            val process = ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-STA",
                "-ExecutionPolicy",
                "Bypass",
                "-File",
                script.toAbsolutePath().toString()
            ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            if (!process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                process.destroyForcibly()
                return null
            }
            val text = output.toFile().takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim().orEmpty()
            return text.takeIf { it.isNotEmpty() }?.let(::File)
        } finally {
            try {
                Files.deleteIfExists(script)
            } catch (_: Throwable) {
            }
            try {
                Files.deleteIfExists(output)
            } catch (_: Throwable) {
            }
        }
    }

    private fun chooseMac(title: String): File? {
        val prompt = title.replace("\r", " ").replace("\n", " ").replace("\\", "\\\\").replace("\"", "\\\"")
        val text = runCommand(
            "osascript", "-e",
            "POSIX path of (choose file with prompt \"$prompt\" of type {\"public.png\"})"
        ) ?: return null
        return text.takeIf { it.isNotEmpty() }?.let(::File)
    }

    private fun chooseLinux(title: String): File? {
        val text = runCommand(
            "zenity", "--file-selection", "--title=$title", "--file-filter=*.png"
        ) ?: runCommand(
            "kdialog", "--getopenfilename", ".", "*.png", "--title", title
        ) ?: return null
        return text.takeIf { it.isNotEmpty() }?.let(::File)
    }

    private fun runCommand(vararg command: String): String? = runCatching {
        val process = ProcessBuilder(*command)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        val output = AtomicReference("")
        val reader = Thread({
            output.set(runCatching {
                process.inputStream.bufferedReader().use { it.readText().trim() }
            }.getOrDefault(""))
        }, "epsilon-file-dialog-reader").apply {
            isDaemon = true
            start()
        }
        if (!process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
            process.destroyForcibly()
            reader.join(1000L)
            return@runCatching null
        }
        reader.join(1000L)
        if (process.exitValue() == 0) output.get() else null
    }.getOrNull()
}
