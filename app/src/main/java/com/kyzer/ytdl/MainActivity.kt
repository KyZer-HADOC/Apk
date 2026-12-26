package com.kyzer.ytdl

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.os.Environment
import dev.ffmpegkit_maintained.ytdlp.YtDlp
import dev.ffmpegkit_maintained.ytdlp.YtDlpRequest
import dev.ffmpegkit_maintained.ytdlp.DownloadProgressCallback
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arthenica.ffmpegkit.FFmpegKit
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

// ------------------------------------------------------------------ colours
private val cBg = Color(0xFF0E0E13)
private val cCard = Color(0xFF181820)
private val cCard2 = Color(0xFF242431)
private val cAccent = Color(0xFFFF3D4A)
private val cText = Color(0xFFF4F4F7)
private val cSub = Color(0xFF9C9CAB)
private const val PROMO_CODE = "YouBe-5641"
private const val PROMO_GEMS = 350
private const val PROMO_SHOP_URL = "https://kyzerhadoc.netlify.app/shop.html"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparent = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(transparent),
            navigationBarStyle = SystemBarStyle.dark(transparent)
        )
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { File(filesDir, "crash.txt").writeText(Log.getStackTraceString(e).take(4000)) } catch (_: Throwable) {}
            prevHandler?.uncaughtException(t, e)
        }
        NewPipe.init(YtDownloader())
        try { YtDlp.init(applicationContext) } catch (e: Exception) { Log.e("KyZerYouBe", "yt-dlp init failed", e) }
        val shared = if (intent?.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT) else null
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = cAccent, background = cBg, surface = cCard,
                    onSurface = cText, onBackground = cText, onPrimary = Color.White
                )
            ) { App(shared) }
        }
    }
}

data class WhatsAppStatusFile(val uri: Uri, val name: String, val mime: String, val size: Long, val modified: Long)

sealed interface Task {
    data object Idle : Task
    data class Running(val stage: String, val fraction: Float?, val detail: String, val title: String) : Task
    data class Done(val file: Engine.Saved) : Task
    data class Failed(val message: String) : Task
}

// --------------------------------------------------------------------- app
@Composable
fun App(shared: String?) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val view = LocalView.current
    val focus = LocalFocusManager.current
    val clipboard = LocalClipboardManager.current
    val urlRegex = remember { Regex("https?://\\S+") }

    var tab by remember { mutableIntStateOf(0) }
    var otherUrl by remember { mutableStateOf("") }
    var otherAudio by remember { mutableStateOf(false) }
    var otherQuality by remember { mutableStateOf("720") }
    var otherBusy by remember { mutableStateOf(false) }
    var otherProgress by remember { mutableStateOf(0f) }
    var otherStatus by remember { mutableStateOf("Paste a video link from TikTok, Facebook, Instagram or another supported site.") }
    var otherSaved by remember { mutableStateOf<String?>(null) }
    val waPrefs = remember { appCtx.getSharedPreferences("whatsapp_status", android.content.Context.MODE_PRIVATE) }
    var waFolderUri by remember { mutableStateOf(waPrefs.getString("media_tree_uri", null)) }
    var waStatuses by remember { mutableStateOf(emptyList<WhatsAppStatusFile>()) }
    var waLoading by remember { mutableStateOf(false) }
    var waMessage by remember { mutableStateOf("Choose your WhatsApp Media folder to view available statuses.") }
    var url by remember { mutableStateOf(urlRegex.find(shared ?: "")?.value ?: "") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<StreamInfo?>(null) }
    var thumb by remember { mutableStateOf<Bitmap?>(null) }
    var videoOpts by remember { mutableStateOf(listOf<VideoOption>()) }
    var mp3Opts by remember { mutableStateOf(listOf<Mp3Option>()) }
    var isVideo by remember { mutableStateOf(true) }
    var selVideo by remember { mutableIntStateOf(0) }
    var selMp3 by remember { mutableIntStateOf(1) }
    var task by remember { mutableStateOf<Task>(Task.Idle) }
    var paused by remember { mutableStateOf(false) }
    var flag by remember { mutableStateOf(CancelFlag()) }
    var history by remember { mutableStateOf(HistoryStore.load(appCtx)) }
    var settings by remember { mutableStateOf(SettingsStore.load(appCtx)) }
    var showSettings by remember { mutableStateOf(false) }
    var showPromo by remember { mutableStateOf(false) }
    var crash by remember {
        mutableStateOf(File(appCtx.filesDir, "crash.txt").takeIf { it.exists() }?.readText())
    }

    DisposableEffect(task is Task.Running) {
        view.keepScreenOn = task is Task.Running
        onDispose { view.keepScreenOn = false }
    }

    fun search() {
        val link = urlRegex.find(url)?.value
        if (link == null) { error = "Please paste a valid YouTube link."; return }
        focus.clearFocus()
        loading = true; error = null; info = null; thumb = null
        if (task !is Task.Running) task = Task.Idle
        thread {
            try {
                val i = StreamInfo.getInfo(link)
                val vo = Engine.videoOptions(i)
                val mo = Engine.mp3Options(i)
                val bmp = try { Engine.loadThumb(i) } catch (e: Exception) { null }
                videoOpts = vo; mp3Opts = mo; thumb = bmp
                val st = settings
                selVideo = if (st.videoHeight == 0 || vo.isEmpty()) 0
                else vo.indexOfFirst { it.height <= st.videoHeight }.takeIf { it >= 0 } ?: (vo.size - 1)
                selMp3 = mo.indexOfFirst { it.kbps == st.mp3Kbps }.takeIf { it >= 0 } ?: 1
                isVideo = st.format == "MP4" && vo.isNotEmpty()
                info = i
            } catch (e: Throwable) {
                error = "Couldn't load this video: ${e.message ?: "unknown error"}"
            }
            loading = false
        }
    }

    fun startDownload() {
        val i = info ?: return
        val vid = isVideo
        val st = settings
        val vo = videoOpts.getOrNull(selVideo)
        val mo = mp3Opts.getOrNull(selMp3)
        if (vid && vo == null) return
        if (!vid && mo == null) return
        val f = CancelFlag()
        flag = f; paused = false
        task = Task.Running("Starting…", 0f, "", i.name)
        thread {
            try {
                val progress = { stage: String, fr: Float?, d: String ->
                    task = Task.Running(stage, fr, d, i.name)
                }
                val saved = if (vid) Engine.runVideo(appCtx, i, vo!!, f, st, progress)
                else Engine.runMp3(appCtx, i, mo!!, f, st, progress)
                HistoryStore.add(
                    appCtx,
                    HistoryItem(
                        i.name, saved.name, saved.uri.toString(), saved.mime,
                        if (vid) "VIDEO" else "MP3",
                        if (vid) "${vo!!.label} · ${vo.container.uppercase()}" else "${mo!!.kbps} kbps MP3",
                        saved.size, System.currentTimeMillis()
                    )
                )
                history = HistoryStore.load(appCtx)
                task = Task.Done(saved)
            } catch (e: Throwable) {
                task = if (f.cancelled) Task.Idle else Task.Failed(errText(e))
            }
        }
    }

    @SuppressLint("NewApi")
    fun startOtherDownload() {
        val link = otherUrl.trim()
        if (!link.startsWith("http://") && !link.startsWith("https://")) { otherStatus = "Please enter a valid http/https link."; return }
        if (otherBusy) return
        otherBusy = true; otherProgress = 0f; otherSaved = null; otherStatus = "Preparing download…"
        thread {
            try {
                val baseDir = File(appCtx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "KyZer YouBe").apply { mkdirs() }
                val jobDir = File(baseDir, "job-" + System.currentTimeMillis()).apply { mkdirs() }
                val template = File(jobDir, "%(title).100s.%(ext)s").absolutePath
                val request = YtDlpRequest(link).setOutputTemplate(template).addOption("--no-playlist").addOption("--newline")
                if (otherAudio) { request.addOption("-x").addOption("--audio-format", "mp3").addOption("--audio-quality", "0") }
                else { val h = otherQuality.toIntOrNull() ?: 720; request.addOption("-f", "bestvideo[height<=$h]+bestaudio/best[height<=$h]/best"); request.addOption("--merge-output-format", "mp4") }
                val response = YtDlp.executeAsync(request, DownloadProgressCallback { progress, eta, line ->
                    otherProgress = (progress / 100f).coerceIn(0f, 1f)
                    otherStatus = line.take(180).ifBlank { "Downloading · ETA ${eta}s" }
                }).get()
                if (!response.isSuccess) throw IOException("yt-dlp exited with code ${response.exitCode}")
                val output = jobDir.listFiles()?.filter { it.isFile }?.maxByOrNull { it.lastModified() } ?: throw IOException("Download finished but output file was not found.")
                val mime = if (otherAudio) "audio/mpeg" else when (output.extension.lowercase()) { "webm" -> "video/webm"; "mkv" -> "video/x-matroska"; else -> "video/mp4" }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, output.name); put(MediaStore.MediaColumns.MIME_TYPE, mime); put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/KyZer YouBe"); put(MediaStore.MediaColumns.IS_PENDING, 1) }
                    val uri = appCtx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Could not create a file in Downloads.")
                    appCtx.contentResolver.openOutputStream(uri)?.use { out -> output.inputStream().use { it.copyTo(out) } } ?: throw IOException("Could not save downloaded file.")
                    values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0); appCtx.contentResolver.update(uri, values, null, null)
                } else {
                    val legacyDir = File(appCtx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "KyZer YouBe").apply { mkdirs() }
                    File(legacyDir, output.name).outputStream().use { out -> output.inputStream().use { it.copyTo(out) } }
                }
                otherProgress = 1f; otherSaved = output.name; otherStatus = "Saved to Downloads/KyZer YouBe"; jobDir.deleteRecursively()
            } catch (e: Throwable) { otherStatus = "Download failed: ${e.cause?.message ?: e.message ?: "Unknown error"}" }
            finally { otherBusy = false }
        }
    }
    fun open(uri: String, mime: String) {
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            Toast.makeText(ctx, "Can't open this file (moved or deleted?)", Toast.LENGTH_SHORT).show()
        }
    }

    fun updateSettings(s: Settings) { settings = s; SettingsStore.save(appCtx, s) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Throwable) {}
            val name = Uri.decode(uri.lastPathSegment ?: "").substringAfter(':').ifEmpty { "Chosen folder" }
            updateSettings(settings.copy(saveMode = 2, customUri = uri.toString(), customName = name))
        }
    }


    fun refreshWhatsAppStatuses() {
        val savedUri = waFolderUri
        if (savedUri.isNullOrBlank()) {
            waStatuses = emptyList()
            waMessage = "Choose the WhatsApp Media folder first."
            return
        }
        waLoading = true
        thread {
            try {
                val root = DocumentFile.fromTreeUri(appCtx, Uri.parse(savedUri))
                    ?: throw IOException("Folder permission is no longer available. Select the folder again.")
                val statusDir = if (root.name == ".Statuses") root else root.findFile(".Statuses")
                    ?: throw IOException("Can't find .Statuses. Select WhatsApp/Media (not the WhatsApp folder).")
                val found = statusDir.listFiles()
                    .filter { it.isFile && (it.type?.startsWith("image/") == true || it.type?.startsWith("video/") == true) }
                    .sortedByDescending { it.lastModified() }
                    .map { WhatsAppStatusFile(it.uri, it.name ?: "WhatsApp status", it.type ?: "application/octet-stream", it.length(), it.lastModified()) }
                waStatuses = found
                waMessage = if (found.isEmpty()) "No saved statuses found. View the status in WhatsApp first, then tap Refresh." else "${found.size} status file(s) found."
            } catch (e: Throwable) {
                waStatuses = emptyList()
                waMessage = e.message ?: "Unable to read WhatsApp statuses."
            } finally { waLoading = false }
        }
    }

    val waFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                waFolderUri = uri.toString()
                waPrefs.edit().putString("media_tree_uri", uri.toString()).apply()
                waMessage = "Folder connected. Loading statuses…"
                refreshWhatsAppStatuses()
            } catch (e: Throwable) {
                waMessage = "Folder access failed: ${e.message}"
            }
        }
    }

    @SuppressLint("NewApi")
    fun saveWhatsAppStatus(item: WhatsAppStatusFile) {
        thread {
            var destination: Uri? = null
            try {
                val isVideo = item.mime.startsWith("video/")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    val relativePath = (if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/KyZer YouBe/WhatsApp Statuses"
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
                        put(MediaStore.MediaColumns.MIME_TYPE, item.mime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    destination = appCtx.contentResolver.insert(collection, values)
                        ?: throw IOException("Couldn't create the destination file.")
                    appCtx.contentResolver.openInputStream(item.uri)?.use { input ->
                        appCtx.contentResolver.openOutputStream(destination!!)?.use { output -> input.copyTo(output) }
                            ?: throw IOException("Couldn't open the destination file.")
                    } ?: throw IOException("The WhatsApp status is no longer available.")
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    appCtx.contentResolver.update(destination!!, values, null, null)
                } else {
                    val base = appCtx.getExternalFilesDir(if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES)
                        ?: throw IOException("External storage is unavailable.")
                    val targetDir = File(base, "KyZer YouBe/WhatsApp Statuses").apply { mkdirs() }
                    val target = File(targetDir, item.name)
                    appCtx.contentResolver.openInputStream(item.uri)?.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                        ?: throw IOException("The WhatsApp status is no longer available.")
                }
                waMessage = "Saved ${item.name} to ${if (isVideo) "Movies" else "Pictures"}/KyZer YouBe/WhatsApp Statuses"
            } catch (e: Throwable) {
                destination?.let { try { appCtx.contentResolver.delete(it, null, null) } catch (_: Throwable) {} }
                waMessage = "Couldn't save status: ${e.message ?: "Unknown error"}"
            }
        }
    }

    LaunchedEffect(tab, waFolderUri) {
        if (tab == 3 && waFolderUri != null && waStatuses.isEmpty() && !waLoading) refreshWhatsAppStatuses()
    }

    BackHandler(showSettings) { showSettings = false }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startDownload()
        else Toast.makeText(ctx, "Storage permission is needed to save files", Toast.LENGTH_LONG).show()
    }

    fun requestAndStart() {
        if (Build.VERSION.SDK_INT < 29 &&
            ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) permLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else startDownload()
    }

    LaunchedEffect(Unit) { if (shared != null && urlRegex.containsMatchIn(shared)) search() }

    Surface(color = cBg, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Header(
                inSettings = showSettings,
                onSettings = { showSettings = !showSettings },
                onPromo = { showPromo = true }
            )
            if (showPromo) {
                AlertDialog(
                    onDismissRequest = { showPromo = false },
                    title = {
                        Text("💎  KyZer YouBe Promo", color = cText, fontWeight = FontWeight.ExtraBold)
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Sign in to your KyZer account on the Gems Shop page, then redeem this code.",
                                color = cSub
                            )
                            Box(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(cCard2)
                                    .padding(14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    PROMO_CODE, color = Color(0xFFFFE5A3),
                                    fontSize = 20.sp, fontWeight = FontWeight.Black
                                )
                            }
                            Text(
                                "🎁  $PROMO_GEMS Gems",
                                color = Color(0xFF73D69B),
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(PROMO_CODE))
                            Toast.makeText(ctx, "Promo code copied", Toast.LENGTH_SHORT).show()
                        }) {
                            Text("Copy Code", color = cAccent, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            showPromo = false
                            runCatching {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PROMO_SHOP_URL)))
                            }.onFailure {
                                Toast.makeText(ctx, "Could not open the Gems Shop page", Toast.LENGTH_LONG).show()
                            }
                        }) {
                            Text("Redeem Gems", color = cAccent, fontWeight = FontWeight.Bold)
                        }
                    },
                    containerColor = cCard,
                    titleContentColor = cText,
                    textContentColor = cSub
                )
            }
            crash?.let {
                CrashCard(
                    it,
                    onCopy = { clipboard.setText(AnnotatedString(it)) },
                    onDismiss = { File(appCtx.filesDir, "crash.txt").delete(); crash = null }
                )
            }
            if (!showSettings) {
                Tabs(tab, history.size) { tab = it }
            }
            Spacer(Modifier.height(12.dp))

            Box(Modifier.weight(1f)) {
                if (showSettings) {
                    SettingsScreen(settings, { updateSettings(it) }, { folderPicker.launch(null) })
                } else if (tab == 0) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp)
                    ) {
                        OutlinedTextField(
                            value = url, onValueChange = { url = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("Paste YouTube link…", color = cSub) },
                            shape = RoundedCornerShape(16.dp),
                            trailingIcon = {
                                TextButton(onClick = {
                                    clipboard.getText()?.text?.let { url = it }
                                }) { Text("Paste", color = cAccent, fontWeight = FontWeight.Bold) }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { search() }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = cAccent, unfocusedBorderColor = cCard2,
                                focusedContainerColor = cCard, unfocusedContainerColor = cCard,
                                cursorColor = cAccent
                            )
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { search() }, enabled = !loading,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cAccent, contentColor = Color.White,
                                disabledContainerColor = cCard2, disabledContentColor = cSub
                            )
                        ) {
                            if (loading) CircularProgressIndicator(
                                Modifier.size(22.dp), color = cAccent, strokeWidth = 2.5.dp
                            ) else Text("🔍  Get video", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }

                        error?.let {
                            Spacer(Modifier.height(12.dp))
                            Text(it, color = cAccent, fontSize = 14.sp)
                        }

                        val i = info
                        if (i == null) {
                            if (!loading && error == null) {
                                Spacer(Modifier.height(28.dp))
                                Text(
                                    "Paste a link above, or use Share → KyZer YouBe from the YouTube app.",
                                    color = cSub, fontSize = 14.sp
                                )
                            }
                        } else {
                            Spacer(Modifier.height(18.dp))
                            VideoCard(i, thumb)
                            Spacer(Modifier.height(18.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                FormatTab("🎬  MP4 · Video", isVideo, Modifier.weight(1f)) { isVideo = true }
                                FormatTab("🎵  MP3 · Audio", !isVideo, Modifier.weight(1f)) { isVideo = false }
                            }
                            Spacer(Modifier.height(16.dp))
                            Text("Choose quality", color = cText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.height(10.dp))

                            if (isVideo) {
                                if (videoOpts.isEmpty()) Text("No video qualities available.", color = cSub)
                                videoOpts.forEachIndexed { idx, o ->
                                    QualityRow(
                                        o.label, o.badge, o.detail,
                                        Engine.fmtSize(o.sizeBytes).let { if (it.isEmpty()) "" else "~ $it" },
                                        selVideo == idx
                                    ) { selVideo = idx }
                                    Spacer(Modifier.height(8.dp))
                                }
                            } else {
                                mp3Opts.forEachIndexed { idx, o ->
                                    val badge = when (o.kbps) { 320 -> "Best"; 128 -> "Standard"; 64 -> "Small"; else -> "" }
                                    QualityRow(
                                        "${o.kbps} kbps", badge, "MP3",
                                        Engine.fmtSize(o.sizeBytes).let { if (it.isEmpty()) "" else "~ $it" },
                                        selMp3 == idx
                                    ) { selMp3 = idx }
                                    Spacer(Modifier.height(8.dp))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                } else if (tab == 2) {
                    OtherDlScreen(otherUrl, { otherUrl = it }, otherAudio, { otherAudio = it }, otherQuality, { otherQuality = it }, otherBusy, otherProgress, otherStatus, otherSaved) { startOtherDownload() }
                } else if (tab == 3) {
                    WhatsAppStatusScreen(
                        statuses = waStatuses, loading = waLoading, message = waMessage,
                        folderConnected = waFolderUri != null,
                        onChooseFolder = { waFolderPicker.launch(null) },
                        onRefresh = { refreshWhatsAppStatuses() },
                        onSave = { saveWhatsAppStatus(it) }
                    )
                } else {
                    HistoryTab(
                        history,
                        onOpen = { open(it.uri, it.mime) },
                        onRemove = { HistoryStore.remove(appCtx, it); history = HistoryStore.load(appCtx) },
                        onClear = { HistoryStore.clear(appCtx); history = emptyList() }
                    )
                }
            }

            val running = task is Task.Running
            if ((!showSettings && tab == 0 && info != null) || running || (!showSettings && tab == 0 && task !is Task.Idle)) {
                val label = if (isVideo) {
                    videoOpts.getOrNull(selVideo)?.let { "⬇  Download MP4 · ${it.label}" } ?: "No MP4 available"
                } else {
                    mp3Opts.getOrNull(selMp3)?.let { "⬇  Download MP3 · ${it.kbps} kbps" } ?: "No audio available"
                }
                val can = info != null && (if (isVideo) videoOpts.isNotEmpty() else mp3Opts.isNotEmpty())
                BottomBar(
                    task = task, paused = paused, canDownload = can, downloadLabel = label,
                    onDownload = { requestAndStart() },
                    onPause = { paused = !paused; flag.paused = paused },
                    onCancel = {
                        flag.cancelled = true; flag.paused = false; paused = false
                        try { FFmpegKit.cancel() } catch (_: Throwable) {}
                    },
                    onOpen = { open(it.uri.toString(), it.mime) },
                    onReset = { task = Task.Idle }
                )
            }
        }
    }
}

@Composable
private fun OtherDlScreen(url: String, onUrl: (String) -> Unit, audio: Boolean, onAudio: (Boolean) -> Unit, quality: String, onQuality: (String) -> Unit, busy: Boolean, progress: Float, status: String, saved: String?, onDownload: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Other DL", color = cText, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
        Text("Download from supported websites using yt-dlp (1000+ extractors).", color = cSub, fontSize = 13.sp)
        OutlinedTextField(value = url, onValueChange = onUrl, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Paste TikTok / Facebook / Instagram / other link…", color = cSub) }, singleLine = true, shape = RoundedCornerShape(16.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = cAccent, unfocusedBorderColor = cCard2, focusedContainerColor = cCard, unfocusedContainerColor = cCard, cursorColor = cAccent))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { FormatTab("🎬  MP4 Video", !audio, Modifier.weight(1f)) { onAudio(false) }; FormatTab("🎵  MP3 Audio", audio, Modifier.weight(1f)) { onAudio(true) } }
        if (!audio) { Text("Maximum video quality", color = cText, fontWeight = FontWeight.Bold); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("360", "480", "720", "1080").forEach { q -> Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (quality == q) cAccent else cCard2).clickable { onQuality(q) }.padding(vertical = 12.dp), contentAlignment = Alignment.Center) { Text(q + "p", color = Color.White, fontWeight = FontWeight.Bold) } } } }
        Button(onClick = onDownload, enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = cAccent, disabledContainerColor = cCard2)) { Text(if (busy) "Downloading…" else "⬇  Download now", color = Color.White, fontWeight = FontWeight.Bold) }
        if (busy || progress > 0f) { LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = cAccent); Text("${(progress * 100).toInt()}%", color = cText, fontWeight = FontWeight.Bold) }
        Text(status, color = if (saved != null) Color(0xFF73D69B) else cSub, fontSize = 13.sp)
        Text("Some websites may block the free extractor runtime or require cookies. Paid TLS-impersonation support is not included.", color = cSub, fontSize = 11.sp)
        Spacer(Modifier.height(16.dp))
    }
}
@Composable
private fun WhatsAppStatusScreen(
    statuses: List<WhatsAppStatusFile>,
    loading: Boolean,
    message: String,
    folderConnected: Boolean,
    onChooseFolder: () -> Unit,
    onRefresh: () -> Unit,
    onSave: (WhatsAppStatusFile) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Text("WhatsApp Status", color = cText, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(5.dp))
        Text("View and save images or videos from statuses you've already viewed in WhatsApp.", color = cSub, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onChooseFolder, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = cAccent)) {
                Text(if (folderConnected) "Change folder" else "Connect WhatsApp", color = Color.White, fontSize = 12.sp)
            }
            Button(onClick = onRefresh, enabled = folderConnected && !loading, shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = cCard2)) {
                Text("↻ Refresh", color = cText, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(message, color = cSub, fontSize = 12.sp)
        if (!folderConnected) {
            Spacer(Modifier.height(12.dp))
            Text("In the folder picker, open Android → media → com.whatsapp → WhatsApp → Media and select Media. For WhatsApp Business, choose com.whatsapp.w4b → WhatsApp Business → Media.", color = cSub, fontSize = 12.sp)
        }
        if (loading) {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = cAccent)
            }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(statuses, key = { it.uri.toString() }) { item ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cCard).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(cCard2), contentAlignment = Alignment.Center) {
                        Text(if (item.mime.startsWith("video/")) "🎬" else "🖼", fontSize = 21.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.name, color = cText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text("${if (item.mime.startsWith("video/")) "Video" else "Image"} · ${Engine.fmtSize(item.size)}", color = cSub, fontSize = 11.sp)
                    }
                    TextButton(onClick = { onSave(item) }) { Text("Save", color = cAccent, fontWeight = FontWeight.Bold) }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

// ------------------------------------------------------------ small pieces
@Composable
private fun Header(inSettings: Boolean, onSettings: () -> Unit, onPromo: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.logo), contentDescription = null,
            modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp))
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text("KyZer ", color = cText, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                Text("YouBe", color = cAccent, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            }
            Text(
                if (inSettings) "Settings" else "Videos & music, your way",
                color = cSub, fontSize = 12.sp
            )
        }
        Box(
            Modifier.size(42.dp).clip(CircleShape)
                .background(cCard2)
                .clickable(onClick = onPromo),
            contentAlignment = Alignment.Center
        ) { Text("💎", color = Color.White, fontSize = 19.sp) }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier.size(42.dp).clip(CircleShape)
                .background(if (inSettings) cAccent else cCard)
                .clickable(onClick = onSettings),
            contentAlignment = Alignment.Center
        ) { Text(if (inSettings) "✕" else "⚙", color = Color.White, fontSize = 18.sp) }
    }
}

@Composable
private fun Tabs(tab: Int, count: Int, onTab: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(14.dp)).background(cCard).padding(4.dp)
    ) {
        TabPill("Download", tab == 0, Modifier.weight(1f)) { onTab(0) }
        TabPill("Other DL", tab == 2, Modifier.weight(1f)) { onTab(2) }
        TabPill("WA Status", tab == 3, Modifier.weight(1f)) { onTab(3) }
        TabPill("History", tab == 1, Modifier.weight(1f)) { onTab(1) }
    }
}

@Composable
private fun TabPill(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(44.dp).clip(RoundedCornerShape(11.dp))
            .background(if (selected) cAccent else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, color = if (selected) Color.White else cSub,
            fontWeight = FontWeight.SemiBold, fontSize = 11.sp
        )
    }
}

@Composable
private fun FormatTab(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(54.dp).clip(RoundedCornerShape(16.dp))
            .background(if (selected) cAccent.copy(alpha = 0.16f) else cCard)
            .border(1.5.dp, if (selected) cAccent else Color.Transparent, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, color = if (selected) cText else cSub,
            fontWeight = FontWeight.Bold, fontSize = 15.sp
        )
    }
}

@Composable
private fun VideoCard(i: StreamInfo, thumb: Bitmap?) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(cCard)) {
        Box {
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(), contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16 / 9f)
                )
            } else {
                Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f).background(cCard2))
            }
            if (i.duration > 0) {
                Text(
                    fmtDuration(i.duration), color = Color.White, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp)
                        .clip(RoundedCornerShape(6.dp)).background(Color(0xCC000000))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }
        Column(Modifier.padding(14.dp)) {
            Text(
                i.name, color = cText, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(i.uploaderName ?: "", color = cSub, fontSize = 13.sp, maxLines = 1)
        }
    }
}

@Composable
private fun QualityRow(
    title: String, badge: String, detail: String, size: String,
    selected: Boolean, onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) cAccent.copy(alpha = 0.14f) else cCard)
            .border(1.5.dp, if (selected) cAccent else Color.Transparent, shape)
            .clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = cText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                if (badge.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        badge, color = cAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp))
                            .background(cAccent.copy(alpha = 0.16f))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
            Text(detail, color = cSub, fontSize = 13.sp)
        }
        if (size.isNotEmpty()) {
            Text(size, color = cSub, fontSize = 13.sp)
            Spacer(Modifier.width(12.dp))
        }
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .border(2.dp, if (selected) cAccent else cSub, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Box(Modifier.size(12.dp).clip(CircleShape).background(cAccent))
        }
    }
}

@Composable
private fun HistoryTab(
    items: List<HistoryItem>,
    onOpen: (HistoryItem) -> Unit,
    onRemove: (HistoryItem) -> Unit,
    onClear: () -> Unit
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No downloads yet", color = cSub, fontSize = 15.sp)
        }
        return
    }
    val fmt = remember { SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()) }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onClear) { Text("Clear all", color = cAccent) }
            }
        }
        items(items) { h ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cCard).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(cCard2),
                    contentAlignment = Alignment.Center
                ) { Text(if (h.kind == "MP3") "🎵" else "🎬", fontSize = 22.sp) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).clickable { onOpen(h) }) {
                    Text(
                        h.title, color = cText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${h.quality} · ${Engine.fmtSize(h.sizeBytes)} · ${fmt.format(Date(h.time))}",
                        color = cSub, fontSize = 12.sp
                    )
                }
                TextButton(onClick = { onRemove(h) }) { Text("✕", color = cSub, fontSize = 16.sp) }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun BottomBar(
    task: Task, paused: Boolean, canDownload: Boolean, downloadLabel: String,
    onDownload: () -> Unit, onPause: () -> Unit, onCancel: () -> Unit,
    onOpen: (Engine.Saved) -> Unit, onReset: () -> Unit
) {
    val btnShape = RoundedCornerShape(16.dp)
    val accentColors = ButtonDefaults.buttonColors(
        containerColor = cAccent, contentColor = Color.White,
        disabledContainerColor = cCard2, disabledContentColor = cSub
    )
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .background(cCard).padding(20.dp)
    ) {
        when (task) {
            is Task.Idle -> Button(
                onClick = onDownload, enabled = canDownload, colors = accentColors, shape = btnShape,
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) { Text(downloadLabel, fontSize = 16.sp, fontWeight = FontWeight.Bold) }

            is Task.Running -> {
                val f = task.fraction
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (paused) "⏸  Paused" else task.stage,
                            color = cText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp
                        )
                        Text(task.title, color = cSub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (f != null) Text(
                        "${(f * 100).toInt()}%", color = cAccent,
                        fontWeight = FontWeight.ExtraBold, fontSize = 22.sp
                    )
                }
                Spacer(Modifier.height(12.dp))
                val barMod = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))
                if (f != null) LinearProgressIndicator(
                    progress = { f }, modifier = barMod, color = cAccent, trackColor = cCard2
                ) else LinearProgressIndicator(modifier = barMod, color = cAccent, trackColor = cCard2)
                Spacer(Modifier.height(8.dp))
                Text(task.detail, color = cSub, fontSize = 12.sp)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (task.stage.startsWith("Downloading")) {
                        Button(
                            onClick = onPause, shape = btnShape,
                            colors = ButtonDefaults.buttonColors(containerColor = cCard2, contentColor = cText),
                            modifier = Modifier.weight(1f).height(50.dp)
                        ) { Text(if (paused) "▶  Resume" else "⏸  Pause", fontWeight = FontWeight.Bold) }
                    }
                    Button(
                        onClick = onCancel, shape = btnShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF3A1D22), contentColor = cAccent
                        ),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) { Text("✕  Cancel", fontWeight = FontWeight.Bold) }
                }
            }

            is Task.Done -> {
                Text("✓  Saved to ${task.file.where}", color = cText, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Spacer(Modifier.height(4.dp))
                Text(task.file.name, color = cSub, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { onOpen(task.file) }, colors = accentColors, shape = btnShape,
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) { Text("▶  Open", fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = onReset, shape = btnShape,
                        colors = ButtonDefaults.buttonColors(containerColor = cCard2, contentColor = cText),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) { Text("Another one", fontWeight = FontWeight.Bold) }
                }
            }

            is Task.Failed -> {
                Text("⚠  ${task.message}", color = cAccent, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onDownload, colors = accentColors, shape = btnShape,
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) { Text("Try again", fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = onReset, shape = btnShape,
                        colors = ButtonDefaults.buttonColors(containerColor = cCard2, contentColor = cText),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) { Text("Dismiss", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(12.dp))
            .background(if (selected) cAccent else cCard)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp)
    ) {
        Text(text, color = if (selected) Color.White else cSub, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = cText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun SettingsScreen(s: Settings, onChange: (Settings) -> Unit, onPickFolder: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        SectionTitle("Default format")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FormatTab("🎬  MP4 · Video", s.format == "MP4", Modifier.weight(1f)) { onChange(s.copy(format = "MP4")) }
            FormatTab("🎵  MP3 · Audio", s.format == "MP3", Modifier.weight(1f)) { onChange(s.copy(format = "MP3")) }
        }
        Spacer(Modifier.height(24.dp))

        SectionTitle("Default video quality")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Best", 1080 to "1080p", 720 to "720p", 480 to "480p", 360 to "360p").forEach { (h, t) ->
                Chip(t, s.videoHeight == h) { onChange(s.copy(videoHeight = h)) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("If that quality isn't available, the closest lower one is used.", color = cSub, fontSize = 12.sp)
        Spacer(Modifier.height(24.dp))

        SectionTitle("Default MP3 quality")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(320, 256, 192, 128, 96, 64).forEach { k ->
                Chip("$k kbps", s.mp3Kbps == k) { onChange(s.copy(mp3Kbps = k)) }
            }
        }
        Spacer(Modifier.height(24.dp))

        SectionTitle("Save location")
        QualityRow(
            "Gallery & Music", "", "Videos → Movies, MP3 → Music (shows in Gallery & music apps)", "",
            s.saveMode == 0
        ) { onChange(s.copy(saveMode = 0)) }
        Spacer(Modifier.height(8.dp))
        QualityRow("Downloads folder", "", "Downloads/KyZer YouBe", "", s.saveMode == 1) { onChange(s.copy(saveMode = 1)) }
        Spacer(Modifier.height(8.dp))
        QualityRow(
            "Choose a folder…", "",
            if (s.customName.isNotEmpty()) s.customName else "Pick any folder on your phone", "",
            s.saveMode == 2
        ) { onPickFolder() }
        Spacer(Modifier.height(24.dp))
    }
}

private fun errText(e: Throwable): String =
    if (e is IOException) e.message ?: "Network/IO error"
    else "${e.javaClass.simpleName}: ${e.message ?: ""}"

@Composable
private fun CrashCard(text: String, onCopy: () -> Unit, onDismiss: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 10.dp)
            .clip(RoundedCornerShape(16.dp)).background(Color(0xFF3A1D22)).padding(14.dp)
    ) {
        Text("⚠  The app crashed last time", color = cAccent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        Text(text.take(500), color = cText, fontSize = 11.sp, maxLines = 8, overflow = TextOverflow.Ellipsis)
        Row {
            TextButton(onClick = onCopy) { Text("Copy error", color = cText) }
            TextButton(onClick = onDismiss) { Text("Dismiss", color = cAccent) }
        }
    }
}

private fun fmtDuration(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}
