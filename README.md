# Mira

Mira is an Android application that provides on-device AI chat capabilities using large language models. The app leverages MediaPipe's LLM inference library to run AI models locally on Android devices, enabling private and offline conversations.

## Features

- **On-Device AI Chat**: Chat with AI models that run entirely on your device without requiring internet connectivity
- **Model Management**: Download and manage AI models directly from within the app
- **File Attachments**: Attach files (images, PDFs, text files) to your conversations for context-aware responses
- **RAG Support**: Retrieval Augmented Generation allows the AI to process attached documents and answer questions based on their content
- **Modern UI**: Built with Jetpack Compose and Material 3 design for a smooth, modern user experience
- **Download Progress Tracking**: Monitor model download progress with real-time updates

## Technical Details

### Architecture

- **Language**: Kotlin
- **UI Framework**: Jetpack Compose
- **Material Design**: Material 3
- **AI Inference**: Google MediaPipe Tasks GenAI (version 0.10.11)
- **Minimum SDK**: 24 (Android 7.0)
- **Target SDK**: 36
- **Compile SDK**: 36

### Current Models

- **Gemma 2B IT GPU**: Google's Gemma 2B instruction-tuned model optimized for GPU inference (~1.4GB)

## Project Structure

```
app/src/main/java/com/example/mira/
├── MainActivity.kt          # Main activity with UI and navigation
├── inference/
│   └── LlmManager.kt        # LLM inference management
└── ui/theme/                # Material 3 theme configuration
```

## Building the Project

### Prerequisites

- Android Studio Hedgehog or later
- Android SDK with API level 36
- JDK 11 or higher
- Gradle 8.13.0

### Build Steps

1. Clone the repository
2. Open the project in Android Studio
3. Sync Gradle dependencies
4. Connect an Android device or start an emulator
5. Run the app

The app will automatically check for existing downloaded models on first launch.

## Usage

1. **Download a Model**: From the model selection screen, tap on an available model to start downloading
2. **Start Chatting**: Once a model is downloaded, tap on it to open the chat interface
3. **Attach Files**: Use the attachment button to add context files to your conversation
4. **Ask Questions**: Type your message and send it to receive AI-generated responses

## Permissions

The app requires the following permissions:

- `INTERNET`: Required for downloading AI models
- `WRITE_EXTERNAL_STORAGE`: Required for saving model files (Android 9 and below)

## Dependencies

### Core Libraries

- AndroidX Core KTX
- AndroidX Lifecycle Runtime KTX
- AndroidX Activity Compose
- Jetpack Compose BOM (2024.09.00)
- Material 3 for Compose
- Material Icons Extended

### AI Libraries

- MediaPipe Tasks GenAI (0.10.11) - On-device LLM inference

## Model Download

Models are downloaded to the app's external files directory and can be reused across app sessions. The download process includes:

- Background downloading with progress tracking
- Automatic completion detection
- Error handling and retry capability

## Limitations

- Models are large files (typically 1GB+) and require significant storage space
- Inference performance depends on device hardware capabilities
- GPU-optimized models require devices with GPU support
- File attachment processing is currently limited to text extraction from PDFs and text files

## Development

### Code Style

The project follows standard Kotlin and Android development conventions. The codebase is organized into logical sections:

- Data classes and model definitions
- Theme configuration
- Model downloader and manager
- Main activity and UI components
- Navigation and screen composables

### Testing

The project includes basic test infrastructure:
- Unit tests (JUnit)
- Android instrumented tests (Espresso)
- Compose UI tests

## License

This project is available for use and modification. Please refer to the license file for specific terms.

## Contributing

Contributions are welcome. Please ensure your code follows the existing style and includes appropriate tests.

## Notes

- The app requires sufficient device storage for model downloads
- First-time model inference may be slower as the model initializes
- GPU acceleration is recommended for best performance
- The app works offline once models are downloaded

