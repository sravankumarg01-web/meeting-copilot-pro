# MeetingCopilot Pro

Self-contained AI meeting assistant. Zero external dependencies -- no Java, Node.js, or Docker installation needed for end users.

## Features
- Real-time speech-to-text (AssemblyAI, Deepgram, or Vosk offline)
- Multi-provider AI answers (OpenAI, Gemini, Claude, Groq, Ollama)
- Built-in AI proxy (replaces FreeLLMAPI -- no Node.js needed)
- Auto mode (picks best available provider) and Fusion mode (multi-model judge)
- Stealth mode (invisible on screen share)
- Session history, document context, job description matching
- Screen capture and region analysis

## Build

```bash
# Fat JAR (single runnable file)
./gradlew fatJar

# Run directly
java --enable-native-access=ALL-UNNAMED -jar build/libs/meeting-copilot-pro-3.0.0-all.jar

# Windows .exe installer (bundles JRE -- customer needs nothing installed)
./gradlew jpackageInstaller

# Portable app (no installer, just a folder with exe + JRE)
./gradlew jpackagePortable
```

## Distribution
- `build/installer/MeetingCopilot-3.0.0.exe` -- Windows installer
- `build/portable/MeetingCopilot/` -- Portable app folder
- `build/libs/meeting-copilot-pro-3.0.0-all.jar` -- Fat JAR (needs Java 17+)
