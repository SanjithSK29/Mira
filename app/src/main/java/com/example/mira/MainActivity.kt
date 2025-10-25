package com.example.mira

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader


// ---------------------------------
// 1. Data Classes & Model Definitions
// ---------------------------------

data class ChatModel(
    val id: String,
    val name: String,
    val description: String,
    val icon: ImageVector,
    val downloadUrl: String,
    var localPath: String? = null,
    var isDownloaded: Boolean = false,
    var isDownloading: Boolean = false,
    var downloadId: Long? = null,
    var downloadProgress: Int = 0 // --- NEW: To track download progress
)

data class ChatMessage(
    val id: Long = System.currentTimeMillis(),
    val text: String? = null,
    val attachments: List<Attachment> = emptyList(),
    val sender: Sender,
    val isLoading: Boolean = false
)

data class Attachment(val uri: Uri, val name: String, val type: AttachmentType)
enum class AttachmentType { IMAGE, PDF, UNKNOWN }
enum class Sender { USER, MODEL }

// ---------------------------------
// 2. App Theme
// ---------------------------------

private val DarkColorPalette = darkColorScheme(primary = Color(0xFF6A8EFE), onPrimary = Color.White, secondary = Color(0xFFC4B5FD), onSecondary = Color.Black, background = Color(0xFF121212), onBackground = Color(0xFFE0E0E0), surface = Color(0xFF1E1E1E), onSurface = Color(0xFFE0E0E0))
val AppTypography = Typography(bodyLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 16.sp), headlineMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 28.sp), headlineSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 24.sp), titleLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 22.sp), bodyMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 14.sp))
val AppShapes = Shapes(medium = RoundedCornerShape(16.dp))

@Composable
fun ChatbotTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColorPalette, typography = AppTypography, shapes = AppShapes, content = content)
}

// ---------------------------------
// 3. Model Downloader & Manager
// ---------------------------------

class ModelDownloader(private val context: Context) {
    private val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun startDownload(model: ChatModel): Long {
        val modelFileName = "${model.id}.gguf"
        val request = DownloadManager.Request(Uri.parse(model.downloadUrl))
            .setTitle("Downloading ${model.name}")
            .setDescription("Downloading AI model file...")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, modelFileName)

        return downloadManager.enqueue(request)
    }

    fun getDownloadProgress(downloadId: Long): Int {
        val query = DownloadManager.Query().setFilterById(downloadId)
        var progress = 0
        downloadManager.query(query)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val status = cursor.getInt(statusIndex)

                if (status == DownloadManager.STATUS_RUNNING) {
                    val totalBytesIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                    val downloadedBytesIndex = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                    val totalBytes = cursor.getLong(totalBytesIndex)
                    val downloadedBytes = cursor.getLong(downloadedBytesIndex)
                    if (totalBytes > 0) {
                        progress = ((downloadedBytes * 100) / totalBytes).toInt()
                    }
                }
            }
        }
        return progress
    }

    fun handleDownloadCompletion(downloadId: Long, onResult: (isSuccess: Boolean, localPath: String?) -> Unit) {
        val query = DownloadManager.Query().setFilterById(downloadId)
        downloadManager.query(query)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val status = cursor.getInt(statusIndex)
                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    val modelId = ModelManager.models.value.find { it.downloadId == downloadId }?.id ?: return
                    val file = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "${modelId}.gguf")
                    onResult(true, file.absolutePath)
                } else {
                    onResult(false, null)
                }
            }
        }
    }
}

object ModelManager {
    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val initialModels = listOf(
        ChatModel(id = "gemma", name = "Gemma 2B", description = "Google's Gemma 2B model (~1.5GB)", icon = Icons.Filled.Star, downloadUrl = "https://huggingface.co/lmstudio-community/gemma-2-2b-it-GGUF/resolve/main/gemma-2-2b-it-Q4_K_M.gguf"),
        ChatModel(id = "phi3", name = "Phi-3 Mini", description = "Microsoft's Phi-3 Mini model (~2.3GB)", icon = Icons.Filled.Bolt, downloadUrl = "https://huggingface.co/microsoft/Phi-3-mini-4k-instruct-gguf/resolve/main/Phi-3-mini-4k-instruct-q4.gguf"),
        ChatModel(id = "mistral", name = "Mistral 7B", description = "Mistral AI's 7B Instruct model (~4.4GB)", icon = Icons.Filled.SmartToy, downloadUrl = "https://huggingface.co/TheBloke/Mistral-7B-Instruct-v0.2-GGUF/resolve/main/mistral-7b-instruct-v0.2.Q4_K_M.gguf")
    )

    private val _models = MutableStateFlow(initialModels)
    val models: StateFlow<List<ChatModel>> = _models.asStateFlow()

    fun checkExistingDownloads(context: Context) {
        coroutineScope.launch {
            val storageDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            if (storageDir == null) {
                Log.e("ModelManager", "External storage directory not found.")
                return@launch
            }
            _models.update { currentModels ->
                currentModels.map {
                    val destinationFile = File(storageDir, "${it.id}.gguf")
                    if (destinationFile.exists()) {
                        it.copy(isDownloaded = true, localPath = destinationFile.absolutePath)
                    } else {
                        it
                    }
                }
            }
        }
    }

    fun startModelDownload(context: Context, model: ChatModel) {
        val downloader = ModelDownloader(context)
        val downloadId = downloader.startDownload(model)
        _models.update { currentModels ->
            currentModels.map { if (it.id == model.id) it.copy(isDownloading = true, downloadId = downloadId) else it }
        }

        coroutineScope.launch {
            var progress = 0
            while (isActive && progress < 100) {
                progress = downloader.getDownloadProgress(downloadId)
                _models.update { currentModels ->
                    currentModels.map { if (it.downloadId == downloadId) it.copy(downloadProgress = progress) else it }
                }
                if (progress == 100) break
                delay(500)
            }
        }
    }

    fun onDownloadCompleted(context: Context, downloadId: Long) {
        val downloader = ModelDownloader(context)
        downloader.handleDownloadCompletion(downloadId) { isSuccess, localPath ->
            _models.update { currentModels ->
                currentModels.map {
                    if (it.downloadId == downloadId) {
                        if (isSuccess && localPath != null) {
                            it.copy(isDownloading = false, isDownloaded = true, localPath = localPath, downloadProgress = 100)
                        } else {
                            it.copy(isDownloading = false, downloadProgress = 0) // Reset on failure
                        }
                    } else {
                        it
                    }
                }
            }
        }
    }
}

// ---------------------------------
// 4. Main Activity
// ---------------------------------

class MainActivity : ComponentActivity() {
    private var downloadReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            ChatbotTheme {
                val context = LocalContext.current

                // --- NEW: Handle download completion events by delegating to ModelManager ---
                DisposableEffect(Unit) {
                    downloadReceiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) {
                            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                            if (id != -1L) {
                                ModelManager.onDownloadCompleted(context, id)
                            }
                        }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        context.registerReceiver(downloadReceiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), RECEIVER_NOT_EXPORTED)
                    } else {
                        context.registerReceiver(downloadReceiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE))
                    }

                    onDispose { context.unregisterReceiver(downloadReceiver) }
                }

                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ChatbotAppNavigator()
                }
            }
        }
    }
}

// ---------------------------------
// 5. App Navigation & UI Screens
// ---------------------------------

@Composable
fun ChatbotAppNavigator() {
    var selectedModel by remember { mutableStateOf<ChatModel?>(null) }
    val models by ModelManager.models.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        ModelManager.checkExistingDownloads(context)
    }

    AnimatedVisibility(visible = selectedModel == null, exit = fadeOut(), enter = fadeIn()) {
        ModelSelectionScreen(
            models = models,
            onModelSelected = { model -> if (model.isDownloaded) selectedModel = model },
            onDownloadClicked = { model -> ModelManager.startModelDownload(context, model) }
        )
    }

    AnimatedVisibility(visible = selectedModel != null, exit = fadeOut(), enter = fadeIn()) {
        selectedModel?.let {
            ChatScreen(model = it, onBackClicked = { selectedModel = null })
        }
    }
}

@Composable
fun ModelSelectionScreen(models: List<ChatModel>, onModelSelected: (ChatModel) -> Unit, onDownloadClicked: (ChatModel) -> Unit) {
    val downloadedModels = models.filter { it.isDownloaded }
    val availableModels = models.filter { !it.isDownloaded && !it.isDownloading }
    val downloadingModels = models.filter { it.isDownloading }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.SmartToy, "Chatbot Icon", modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text("Welcome to AI Chat", style = MaterialTheme.typography.headlineMedium)
        Text("Select a model to get started.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
        Spacer(Modifier.height(32.dp))

        LazyColumn(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (downloadedModels.isNotEmpty()) {
                item { Text("My Models", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp, top = 24.dp)) }
                items(downloadedModels) { model -> ModelCard(model = model, onClick = { onModelSelected(model) }) }
            }
            if (downloadingModels.isNotEmpty()) {
                item { Text("Downloading...", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp, top = 24.dp)) }
                items(downloadingModels) { model -> ModelCard(model = model, onClick = { }) }
            }
            if (availableModels.isNotEmpty()) {
                item { Text("Available Models", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp, top = 24.dp)) }
                items(availableModels) { model -> ModelCard(model = model, onClick = { onDownloadClicked(model) }) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelCard(model: ChatModel, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(modifier = Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(model.icon, model.name, modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)).padding(8.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(model.name, style = MaterialTheme.typography.titleLarge)
                Text(model.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
            }
            Spacer(Modifier.width(16.dp))
            // --- NEW: Show LinearProgressIndicator with percentage ---
            if (model.isDownloading) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LinearProgressIndicator(progress = { model.downloadProgress / 100f }, modifier = Modifier.width(80.dp))
                    Text("${model.downloadProgress}%", style = MaterialTheme.typography.bodySmall)
                }
            } else if (!model.isDownloaded) {
                Icon(Icons.Filled.Download, "Download Model", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

// --- REMAINING UI CODE (UNCHANGED) ---

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(model: ChatModel, onBackClicked: () -> Unit) {
    val messages = remember { mutableStateListOf<ChatMessage>() }
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val context = LocalContext.current
    var stagedAttachments by remember { mutableStateOf<List<Attachment>>(emptyList()) }

    val llmManager = remember {
        model.localPath?.let { LlmManager(context, it) }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { stagedAttachments = stagedAttachments + getAttachmentFromUri(context, it) }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    fun handleSend(messageText: String) {
        val userMessage = ChatMessage(text = messageText, attachments = stagedAttachments, sender = Sender.USER)
        messages.add(userMessage)
        stagedAttachments = emptyList()

        val responseMessage = ChatMessage(sender = Sender.MODEL, isLoading = true)
        messages.add(responseMessage)

        coroutineScope.launch(Dispatchers.IO) {
            val response = if (llmManager != null) {
                val ragPrompt = buildRagPrompt(context, userMessage.text, userMessage.attachments)
                llmManager.generateResponse(ragPrompt)
            } else {
                "Error: Model not loaded. Please select a downloaded model."
            }
            withContext(Dispatchers.Main) {
                val updatedMessage = responseMessage.copy(text = response, isLoading = false)
                messages[messages.size - 1] = updatedMessage
            }
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text(model.name) }, navigationIcon = { IconButton(onClick = onBackClicked) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)) },
        bottomBar = { ChatInputBar(stagedAttachments, { attachment -> stagedAttachments = stagedAttachments - attachment }, ::handleSend) { filePickerLauncher.launch("*/*") } }
    ) { paddingValues ->
        Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            if (messages.isEmpty()) {
                EmptyChatView(onPromptClicked = ::handleSend)
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(messages) { message -> MessageBubble(message) }
                }
            }
        }
    }
}

@Composable
fun ChatInputBar(stagedAttachments: List<Attachment>, onRemoveAttachment: (Attachment) -> Unit, onSend: (String) -> Unit, onAttachFile: () -> Unit) {
    var text by remember { mutableStateOf("") }

    Surface(modifier = Modifier.fillMaxWidth(), tonalElevation = 3.dp) {
        Column {
            LazyRow(modifier = Modifier.padding(start = 12.dp, top = 8.dp)) {
                items(stagedAttachments) { attachment -> AttachmentChip(attachment, onRemove = { onRemoveAttachment(attachment) }) }
            }
            Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp).navigationBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onAttachFile) { Icon(Icons.Filled.AttachFile, "Attach File", tint = MaterialTheme.colorScheme.primary) }
                TextField(value = text, onValueChange = { text = it }, modifier = Modifier.weight(1f), placeholder = { Text("Type a message...") }, colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, disabledContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent))
                IconButton(onClick = { if (text.isNotBlank() || stagedAttachments.isNotEmpty()) { onSend(text); text = "" } }, enabled = text.isNotBlank() || stagedAttachments.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = if (text.isNotBlank() || stagedAttachments.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f))
                }
            }
        }
    }
}

@Composable
fun MessageBubble(message: ChatMessage) {
    val isUser = message.sender == Sender.USER
    val bubbleColor = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val textColor = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface

    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Box(modifier = Modifier.widthIn(max = 300.dp).background(bubbleColor, RoundedCornerShape(20.dp)).padding(8.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (message.attachments.isNotEmpty()) { message.attachments.forEach { AttachmentPreview(it) } }
                if (!message.text.isNullOrBlank()) { Text(text = message.text, color = textColor, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) }
                if (message.isLoading) { CircularProgressIndicator(modifier = Modifier.size(20.dp).align(Alignment.CenterHorizontally)) }
            }
        }
    }
}

@Composable
fun AttachmentPreview(attachment: Attachment) {
    val context = LocalContext.current
    val icon = when (attachment.type) { AttachmentType.IMAGE -> Icons.Filled.Image; AttachmentType.PDF -> Icons.Filled.PictureAsPdf; else -> Icons.Filled.InsertDriveFile }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.background.copy(alpha = 0.3f), modifier = Modifier.fillMaxWidth().clickable {
        val intent = Intent(Intent.ACTION_VIEW).apply { setDataAndType(attachment.uri, context.contentResolver.getType(attachment.uri)); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        try { context.startActivity(intent) } catch (e: Exception) { /* Show toast */ }
    }) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, "Attachment Icon", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(12.dp))
            Text(attachment.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        }
    }
}

@Composable
fun AttachmentChip(attachment: Attachment, onRemove: () -> Unit) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.padding(end = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            val icon = when (attachment.type) { AttachmentType.IMAGE -> Icons.Filled.Image; AttachmentType.PDF -> Icons.Filled.PictureAsPdf; else -> Icons.Filled.InsertDriveFile }
            Icon(icon, "Attachment type", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(attachment.name, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Filled.Close, "Remove attachment", modifier = Modifier.size(18.dp).clickable(onClick = onRemove))
        }
    }
}

@Composable
fun EmptyChatView(onPromptClicked: (String) -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.Chat, "Empty Chat", modifier = Modifier.size(80.dp), tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.4f))
        Spacer(Modifier.height(16.dp))
        Text("Start a conversation", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f))
        Text("Ask a question or try one of the prompts below.", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp), color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
        Spacer(Modifier.height(32.dp))
        val samplePrompts = listOf("Explain quantum computing", "Latest AI trends?", "Poem about rain")
        samplePrompts.forEach { prompt -> OutlinedButton(onClick = { onPromptClicked(prompt) }, shape = RoundedCornerShape(20.dp), modifier = Modifier.padding(vertical = 4.dp).fillMaxWidth(0.8f)) { Text(prompt, textAlign = TextAlign.Center) } }
    }
}

private suspend fun buildRagPrompt(context: Context, question: String?, attachments: List<Attachment>): String {
    if (attachments.isEmpty()) return question ?: ""
    val stringBuilder = StringBuilder()
    stringBuilder.append("CONTEXT:\n")
    for (attachment in attachments) {
        try {
            stringBuilder.append(readFileContent(context, attachment.uri)).append("\n\n")
        } catch (e: Exception) { /* Handle error */ }
    }
    stringBuilder.append("QUESTION: $question")
    return stringBuilder.toString()
}

private suspend fun readFileContent(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
    val stringBuilder = StringBuilder()
    context.contentResolver.openInputStream(uri)?.use { BufferedReader(InputStreamReader(it)).useLines { lines -> lines.forEach { line -> stringBuilder.append(line).append('\n') } } }
    stringBuilder.toString()
}

private fun getAttachmentFromUri(context: Context, uri: Uri): Attachment {
    val mimeType = context.contentResolver.getType(uri)
    var displayName = "file"
    context.contentResolver.query(uri, null, null, null, null)?.use {
        if (it.moveToFirst()) {
            val nameIndex = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex != -1) displayName = it.getString(nameIndex)
        }
    }
    val type = when { mimeType?.startsWith("image/") == true -> AttachmentType.IMAGE; mimeType == "application/pdf" -> AttachmentType.PDF; else -> AttachmentType.UNKNOWN }
    return Attachment(uri, displayName, type)
}

class LlmManager(context: Context, modelPath: String) {
    private var llmInference: LlmInference? = null

    init {
        try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelPath)
                .build()
            llmInference = LlmInference.createFromOptions(context, options)
        } catch (e: Exception) {
            Log.e("LlmManager", "Error initializing LlmInference", e)
        }
    }

    fun generateResponse(prompt: String): String {
        val inferenceInstance = llmInference
        return if (inferenceInstance != null) {
            try {
                inferenceInstance.generateResponse(prompt)
            } catch (e: Exception) {
                Log.e("LlmInference", "Error generating response", e)
                "Error: Could not generate a response."
            }
        } else {
            "Error: Model is not initialized."
        }
    }
}
