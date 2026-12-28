package com.zipgrab.app

import android.Manifest
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.regex.Pattern

class MainActivity : ComponentActivity() {
    companion object {
        private const val REQ_PERMISSIONS = 2001
        private const val PREFS_NAME = "zipgrab_prefs"
        private const val KEY_CONCURRENT_FRAGMENTS = "concurrent_fragments"
        private val FRAGMENT_OPTIONS = listOf(2, 4, 8, 16)
        private val URL_PATTERN = Pattern.compile("https?://\\S+")
    }

    private val incomingUrls = mutableStateListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        val bgColor = AndroidColor.parseColor("#141414")
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(bgColor),
            navigationBarStyle = SystemBarStyle.dark(bgColor)
        )
        super.onCreate(savedInstanceState)

        handleShareIntent(intent)
        requestRuntimePermissionsIfNeeded()
        ZipGrabEngine.initAsync(this)

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedFragments = prefs.getInt(KEY_CONCURRENT_FRAGMENTS, 4)
        val initialFragments = if (savedFragments in FRAGMENT_OPTIONS) savedFragments else 4

        setContent {
            ZipGrabTheme {
                ZipGrabScreen(
                    initialFragments = initialFragments,
                    incomingUrls = incomingUrls,
                    onConsumeIncomingUrls = {
                        val copy = incomingUrls.toList()
                        incomingUrls.clear()
                        copy
                    },
                    onSaveFragments = { value ->
                        prefs.edit().putInt(KEY_CONCURRENT_FRAGMENTS, value).apply()
                    },
                    onShareLastZip = { shareLastZip() },
                    onOpenDownloads = { openDownloadsOrShare() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null || Intent.ACTION_SEND != intent.action) {
            return
        }
        val shared = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val matcher = URL_PATTERN.matcher(shared)
        var found = false
        while (matcher.find()) {
            incomingUrls.add(matcher.group())
            found = true
        }
        if (!found) {
            val trimmed = shared.trim()
            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                incomingUrls.add(trimmed)
            }
        }
    }

    private fun requestRuntimePermissionsIfNeeded() {
        val needed = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), REQ_PERMISSIONS)
        }
    }

    private fun shareLastZip() {
        val bridge = ZipGrabEngine.getBridge() ?: return
        val uri = bridge.lastSavedUri
        val path = bridge.lastSavedPath
        if (uri == null) {
            AlertDialog.Builder(this)
                .setTitle(R.string.app_name)
                .setMessage(if (path != null) "Saved to: $path" else "No zip file created yet.")
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(share, "Share ZipGrab archive"))
    }

    private fun openDownloadsOrShare() {
        val bridge = ZipGrabEngine.getBridge()
        if (bridge?.lastSavedUri != null) {
            shareLastZip()
            return
        }
        try {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        } catch (_: Exception) {
            shareLastZip()
        }
    }
}

private val ZipGrabColors = darkColorScheme(
    primary = Color(0xFF1557B0),
    onPrimary = Color.White,
    secondaryContainer = Color(0xFF283B5E),
    onSecondaryContainer = Color(0xFFEAF1FF),
    background = Color(0xFF141414),
    onBackground = Color(0xFFEEEEEE),
    surface = Color(0xFF141414),
    onSurface = Color(0xFFEEEEEE),
    surfaceVariant = Color(0xFF1F1F1F),
    onSurfaceVariant = Color(0xFFBDBDBD),
    outline = Color(0xFF5A5A5A),
)

@Composable
private fun ZipGrabTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ZipGrabColors,
        content = content
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ZipGrabScreen(
    initialFragments: Int,
    incomingUrls: List<String>,
    onConsumeIncomingUrls: () -> List<String>,
    onSaveFragments: (Int) -> Unit,
    onShareLastZip: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val fragmentOptions = remember { listOf(2, 4, 8, 16) }

    var linkText by remember { mutableStateOf("") }
    var concurrentFragments by remember { mutableIntStateOf(initialFragments) }
    var showConsole by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(ZipGrabStatus()) }

    LaunchedEffect(incomingUrls.size) {
        if (incomingUrls.isNotEmpty()) {
            val urls = onConsumeIncomingUrls()
            if (urls.isNotEmpty()) {
                val joined = urls.joinToString("\n")
                linkText = if (linkText.isBlank()) joined else "${linkText.trimEnd()}\n$joined"
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            if (ZipGrabEngine.isReady()) {
                status = ZipGrabEngine.readStatus()
            } else {
                val err = ZipGrabEngine.getStartupError()
                if (err != null) {
                    status = status.copy(simple = "Startup error: $err")
                }
            }
            delay(if (status.busy || showConsole) 350L else 800L)
        }
    }

    fun pasteClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = clipboard?.primaryClip
        val pasted = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
        } else {
            ""
        }
        if (pasted.isEmpty()) {
            scope.launch { snackbarHostState.showSnackbar("Clipboard is empty") }
            return
        }
        linkText = if (linkText.isBlank()) pasted else "${linkText.trimEnd()}\n$pasted"
    }

    fun triggerDownload() {
        if (status.busy) {
            scope.launch { snackbarHostState.showSnackbar("Wait for the current zip to finish.") }
            return
        }
        val urls = linkText.split(Regex("\\s+"))
            .map { it.trim() }
            .filter { it.startsWith("https://") || it.startsWith("http://") }
        if (urls.isEmpty()) {
            scope.launch { snackbarHostState.showSnackbar("Paste at least one http/https link.") }
            return
        }
        ZipGrabEngine.startDownload(context, urls, concurrentFragments) { error ->
            if (error != null) {
                scope.launch { snackbarHostState.showSnackbar(error) }
            }
        }
    }

    Scaffold(
        containerColor = Color(0xFF141414),
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                FloatingActionButton(
                    onClick = { pasteClipboard() },
                    containerColor = Color(0xFF1557B0),
                    contentColor = Color.White,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentPaste,
                        contentDescription = "Paste video link"
                    )
                }
                FloatingActionButton(
                    onClick = { triggerDownload() },
                    containerColor = Color(0xFF1557B0),
                    contentColor = Color.White,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    if (status.busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = Color.White,
                            strokeWidth = 2.5.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Download,
                            contentDescription = "Download zip"
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 160.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { showConsole = !showConsole }) {
                    Icon(
                        imageVector = Icons.Outlined.Terminal,
                        contentDescription = "Toggle console",
                        tint = if (showConsole) Color(0xFF8AB4F8) else Color(0xFFEEEEEE)
                    )
                }
                IconButton(onClick = onOpenDownloads) {
                    Icon(
                        imageVector = Icons.Outlined.Subscriptions,
                        contentDescription = "Downloads and archives",
                        tint = Color(0xFFEEEEEE)
                    )
                }
            }

            Text(
                text = "ZipGrab",
                fontSize = 32.sp,
                fontWeight = FontWeight.Normal,
                color = Color(0xFFEEEEEE),
                modifier = Modifier.padding(top = 12.dp, bottom = 22.dp)
            )

            OutlinedTextField(
                value = linkText,
                onValueChange = { linkText = it },
                label = { Text("Video link") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 1,
                maxLines = 6,
                shape = RoundedCornerShape(6.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color(0xFF8AB4F8),
                    unfocusedBorderColor = Color(0xFF6B6B6B),
                    focusedLabelColor = Color(0xFF8AB4F8),
                    unfocusedLabelColor = Color(0xFFAAAAAA),
                    focusedTextColor = Color(0xFFEEEEEE),
                    unfocusedTextColor = Color(0xFFEEEEEE),
                    cursorColor = Color(0xFF8AB4F8)
                ),
                trailingIcon = if (linkText.isNotEmpty()) {
                    {
                        IconButton(onClick = { linkText = "" }) {
                            Icon(
                                imageVector = Icons.Outlined.Clear,
                                contentDescription = "Clear links",
                                tint = Color(0xFFAAAAAA)
                            )
                        }
                    }
                } else null
            )

            Spacer(modifier = Modifier.height(14.dp))

            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth()
            ) {
                fragmentOptions.forEachIndexed { index, count ->
                    SegmentedButton(
                        modifier = Modifier.weight(1f),
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = fragmentOptions.size
                        ),
                        onClick = {
                            concurrentFragments = count
                            onSaveFragments(count)
                        },
                        selected = concurrentFragments == count,
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = Color(0xFF283B5E),
                            activeContentColor = Color(0xFFEAF1FF),
                            activeBorderColor = Color(0xFF5C7CB8),
                            inactiveContainerColor = Color(0xFF141414),
                            inactiveContentColor = Color(0xFFCCCCCC),
                            inactiveBorderColor = Color(0xFF555555)
                        ),
                        label = {
                            Text(
                                text = "${count}x",
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                }
            }

            val showStatus = status.busy || status.pct > 0 || status.saved ||
                (status.simple.isNotEmpty() && status.simple != "Paste links to start")

            if (showStatus) {
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = status.simple,
                    color = Color(0xFFE0E0E0),
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (status.pct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF4C8DF6),
                    trackColor = Color(0xFF2B2B2B)
                )
                if (status.saved && !status.busy) {
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(onClick = onShareLastZip) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("Share zip")
                    }
                }
            }

            AnimatedVisibility(visible = showConsole) {
                Column(modifier = Modifier.padding(top = 20.dp)) {
                    val consoleScroll = rememberScrollState()
                    LaunchedEffect(status.log.size) {
                        consoleScroll.animateScrollTo(consoleScroll.maxValue)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 160.dp, max = 300.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black)
                            .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(8.dp))
                            .padding(12.dp)
                            .verticalScroll(consoleScroll)
                    ) {
                        val logText = buildString {
                            append("Live status: ").append(status.live)
                            append(" (--concurrent-fragments ").append(concurrentFragments).append(")\n\n")
                            if (status.log.isEmpty()) {
                                append("No logs yet.")
                            } else {
                                append(status.log.joinToString("\n"))
                            }
                        }
                        Text(
                            text = logText,
                            color = Color(0xFF99FF99),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        }
    }
}
