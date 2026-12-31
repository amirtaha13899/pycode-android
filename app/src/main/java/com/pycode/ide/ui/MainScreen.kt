package com.pycode.ide.ui

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.pycode.ide.AppState
import com.pycode.ide.EditorFile
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.subscribeEvent
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import org.eclipse.tm4e.core.registry.IThemeSource

@Composable
fun MainScreen(vm: AppState) {
    val context = LocalContext.current
    var showFiles by remember { mutableStateOf(false) }
    val editorRef = remember { mutableStateOf<io.github.rosemoe.sora.widget.CodeEditor?>(null) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopBar(vm, onFiles = { showFiles = !showFiles })
            if (showFiles) {
                FilePanel(vm, onClose = { showFiles = false })
            }
            FileTabs(vm)
            Box(modifier = Modifier.weight(1f)) {
                SoraEditor(vm, editorRef)
            }
            QuickKeys(vm, editorRef)
            ConsolePanel(vm)
        }
        vm.inputRequest?.let { req ->
            Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                InputDialog(vm, req)
            }
        }
    }
}

@Composable
fun TopBar(vm: AppState, onFiles: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onFiles) { Text(if (vm.languageFa) "فایل‌ها" else "Files") }
        Spacer(Modifier.width(8.dp))
        Text(
            text = vm.currentFile?.name ?: "",
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.weight(1f))
        Button(onClick = { if (vm.running) vm.stop() else vm.runCurrent() }) {
            Text(if (vm.running) (if (vm.languageFa) "توقف" else "Stop") else (if (vm.languageFa) "اجرا" else "Run"))
        }
        Spacer(Modifier.width(4.dp))
        TextButton(onClick = { vm.isDark = !vm.isDark }) {
            Text(if (vm.isDark) "☀" else "🌙")
        }
        TextButton(onClick = { vm.languageFa = !vm.languageFa }) {
            Text(if (vm.languageFa) "EN" else "FA")
        }
    }
}

@Composable
fun FileTabs(vm: AppState) {
    if (vm.files.isEmpty()) return
    TabRow(selectedTabIndex = vm.currentFileIndex.coerceIn(0, (vm.files.size - 1).coerceAtLeast(0))) {
        vm.files.forEachIndexed { idx, f ->
            Tab(
                selected = idx == vm.currentFileIndex,
                onClick = { vm.currentFileIndex = idx },
                text = { Text(f.name) },
            )
        }
    }
}

@Composable
fun SoraEditor(vm: AppState, editorRef: androidx.compose.runtime.MutableState<io.github.rosemoe.sora.widget.CodeEditor?>) {
    val context = LocalContext.current
    val editor = remember { CodeEditor(context) }

    // configure once
    LaunchedEffect(Unit) {
        editorRef.value = editor
        try {
            FileProviderRegistry.getInstance().addFileProvider(AssetsFileResolver(context.assets))
            GrammarRegistry.getInstance().loadGrammars("textmate/languages.json")
        } catch (e: Exception) {
            android.util.Log.w("SoraEditor", "grammar load failed", e)
        }
        editor.isLineNumberEnabled = true
        editor.setWordwrap(false)
        editor.tabWidth = 4
        editor.setTextSize(vm.fontSize)
        try {
            editor.typefaceText = androidx.core.content.res.ResourcesCompat.getFont(context, com.pycode.ide.R.font.jetbrains_mono_regular)
        } catch (e: Exception) {
            android.util.Log.w("SoraEditor", "font load failed", e)
        }
    }

    // theme + language when themeName changes
    LaunchedEffect(vm.themeName, vm.isDark) {
        try {
            val lang = TextMateLanguage.create("source.python", true)
            editor.setEditorLanguage(lang)
        } catch (e: Exception) {
            android.util.Log.w("SoraEditor", "language set failed", e)
        }
        applyTheme(editor, vm.themeName, vm.isDark, context)
    }

    // sync content from vm to editor when file changes
    val currentPath = vm.currentFile?.path
    LaunchedEffect(currentPath) {
        val f = vm.currentFile
        if (f != null) {
            editor.setText(f.content)
        }
    }

    // sync editor -> vm on text change
    DisposableEffect(editor) {
        val listener = object : io.github.rosemoe.sora.event.EventReceiver<io.github.rosemoe.sora.event.ContentChangeEvent> {
            override fun onReceive(event: io.github.rosemoe.sora.event.ContentChangeEvent, unsubscribe: io.github.rosemoe.sora.event.Unsubscribe) {
                val text = editor.text.toString()
                vm.currentFile?.content = text
                vm.saveCurrent()
            }
        }
        val receipt = editor.subscribeEvent<io.github.rosemoe.sora.event.ContentChangeEvent>(listener)
        onDispose { receipt.unsubscribe() }
    }

    AndroidView(
        factory = { ctx ->
            (editor.parent as? ViewGroup)?.removeView(editor)
            editor
        },
        modifier = Modifier.fillMaxSize(),
    )

    // jump to traceback line
    LaunchedEffect(vm.lastTraceback) {
        val t = vm.lastTraceback ?: return@LaunchedEffect
        try {
            if (t.first == vm.currentFile?.path) {
                editor.setSelection(t.second - 1, (t.third - 1).coerceAtLeast(0))
            }
        } catch (_: Exception) {}
    }
}

private fun applyTheme(editor: CodeEditor, name: String, isDark: Boolean, context: android.content.Context) {
    try {
        val assetPath = when (name) {
            "Dracula" -> "textmate/themes/dracula.json"
            "Monokai" -> "textmate/themes/monokai.json"
            "One Dark" -> "textmate/themes/one_dark.json"
            "Light" -> "textmate/themes/light.json"
            else -> "textmate/themes/dark_plus.json"
        }
        val stream = context.assets.open(assetPath)
        val themeSource = IThemeSource.fromInputStream(stream, assetPath, null)
        val themeModel = io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel(themeSource, name)
        val registry = ThemeRegistry.getInstance()
        registry.setTheme(themeModel)
        val colorScheme = io.github.rosemoe.sora.langs.textmate.TextMateColorScheme.create(registry, themeModel)
        editor.colorScheme = colorScheme
        colorScheme.attachEditor(editor)
    } catch (e: Exception) {
        android.util.Log.w("SoraEditor", "theme apply failed", e)
    }
}

@Composable
fun QuickKeys(vm: AppState, editorRef: androidx.compose.runtime.MutableState<io.github.rosemoe.sora.widget.CodeEditor?>) {
    val keys = listOf("Tab", "(", ")", "[", "]", "{", "}", ":", "\"", "=", "#")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .background(MaterialTheme.colorScheme.surface)
            .padding(4.dp),
    ) {
        keys.forEach { k ->
            TextButton(onClick = {
                val e = editorRef.value ?: return@TextButton
                val insert = if (k == "Tab") "    " else k
                e.insertText(insert, 0)
            }) { Text(k) }
        }
    }
}

@Composable
fun ConsolePanel(vm: AppState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp)
            .background(Color(0xFF1E1E1E))
            .padding(8.dp),
    ) {
        Text(
            text = if (vm.languageFa) "کنسول" else "Console",
            color = Color(0xFFD4D4D4),
            fontWeight = FontWeight.Bold,
        )
        androidx.compose.foundation.lazy.LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(vm.console.size) { i ->
                val line = vm.console[i]
                Text(
                    text = line.text,
                    color = if (line.isError) Color(0xFFFF6B6B) else Color(0xFFD4D4D4),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
fun FilePanel(vm: AppState, onClose: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxHeight(0.4f)) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (vm.languageFa) "فایل‌ها" else "Files", fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { vm.newFile("new.py") }) { Text("+") }
                TextButton(onClick = onClose) { Text("×") }
            }
            vm.files.forEachIndexed { idx, f ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { vm.currentFileIndex = idx },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(f.name, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.deleteFile(idx) }) { Text("🗑") }
                }
            }
        }
    }
}

@Composable
fun InputDialog(vm: AppState, req: com.pycode.ide.InputRequest) {
    var value by remember { mutableStateOf("") }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(req.prompt.ifBlank { if (vm.languageFa) "ورودی" else "Input" })
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier.fillMaxWidth().height(120.dp).focusRequester(focus),
                textStyle = androidx.compose.ui.text.TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrect = false),
            )
            Row {
                Button(onClick = { vm.provideInput(req.id, value) }) {
                    Text(if (vm.languageFa) "ارسال" else "Send")
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { vm.stop() }) {
                    Text(if (vm.languageFa) "توقف" else "Stop")
                }
            }
        }
    }
}