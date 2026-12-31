package copilot;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.vosk.Model;
import org.vosk.Recognizer;

import javax.sound.sampled.AudioFormat;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Speech-to-text using Vosk (offline, local, no GPU needed).
 * Downloads a small English model on first run (~50MB).
 */
public class Transcriber {

    private static final String MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip";
    private static final String MODEL_DIR_NAME = "vosk-model-en-us-0.22-lgraph"; // larger, more accurate model
    private static final String SMALL_MODEL_DIR = "vosk-model-small-en-us-0.15";

    private final BlockingQueue<byte[]> audioQueue;
    private final Consumer<String> textCallback;
    private final Consumer<String> statusCallback;
    private volatile boolean running = false;
    private Thread thread;
    private Model model;

    public Transcriber(BlockingQueue<byte[]> audioQueue,
                       Consumer<String> textCallback,
                       Consumer<String> statusCallback) {
        this.audioQueue = audioQueue;
        this.textCallback = textCallback;
        this.statusCallback = statusCallback;
    }

    /**
     * Download and extract Vosk model if not present.
     */
    private Path ensureModel() throws IOException {
        Path appDir = Path.of(System.getProperty("user.home"), ".meeting-copilot");
        Path modelDir = appDir.resolve(MODEL_DIR_NAME);

        // Prefer the larger model if available, fall back to small
        if (!Files.isDirectory(modelDir)) {
            modelDir = appDir.resolve(SMALL_MODEL_DIR);
        }

        // Check if model files are directly in appDir (wrong extraction)
        if (!Files.isDirectory(modelDir) && Files.exists(appDir.resolve("conf"))) {
            statusCallback.accept("[Fixing model directory structure...]");
            Files.createDirectories(modelDir);
            for (String sub : new String[]{"README", "am", "conf", "graph", "ivector"}) {
                Path src = appDir.resolve(sub);
                Path dst = modelDir.resolve(sub);
                if (Files.exists(src) && !Files.exists(dst)) {
                    Files.move(src, dst);
                }
            }
        }

        if (Files.isDirectory(modelDir) && Files.exists(modelDir.resolve("conf"))) {
            statusCallback.accept("[Speech model found [OK] ]");
            return modelDir;
        }

        statusCallback.accept("[Downloading speech model (~50MB, one-time)...]");
        Files.createDirectories(appDir);

        try (InputStream in = new java.net.URL(MODEL_URL).openStream();
             ZipInputStream zis = new ZipInputStream(in)) {

            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                Path outPath = appDir.resolve(entry.getName());
                if (entry.isDirectory()) {
                    Files.createDirectories(outPath);
                } else {
                    Files.createDirectories(outPath.getParent());
                    Files.copy(zis, outPath);
                }
                zis.closeEntry();
            }
        } catch (Exception e) {
            statusCallback.accept("[Model download failed: " + e.getMessage() + "]");
            throw new IOException("Failed to download Vosk model", e);
        }

        statusCallback.accept("[Speech model ready [OK] ]");
        return modelDir;
    }

    public void start() {
        running = true;
        thread = new Thread(() -> {
            try {
                Path modelPath = ensureModel();
                model = new Model(modelPath.toString());
                statusCallback.accept("[Vosk model loaded [OK] ]");

                try (Recognizer recognizer = new Recognizer(model, 16000)) {
                    statusCallback.accept("[Vosk recognizer ready -- speak now!]");
                    while (running) {
                        byte[] audioChunk;
                        try {
                            audioChunk = audioQueue.poll(1, java.util.concurrent.TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            break;
                        }

                        if (audioChunk == null) continue;

                statusCallback.accept(""); // silent processing

                        // Check audio level
                        int maxAmplitude = 0;
                        for (int i = 0; i < audioChunk.length - 1; i += 2) {
                            int sample = (audioChunk[i + 1] << 8) | (audioChunk[i] & 0xFF);
                            maxAmplitude = Math.max(maxAmplitude, Math.abs(sample));
                        }
                        if (maxAmplitude < 100) {
                            statusCallback.accept("[[!] Mic silent -- check audio source]");
                        }

                        // Feed audio to recognizer in small pieces
                        int offset = 0;
                        int chunkSize = 4096;
                        while (offset < audioChunk.length) {
                            int len = Math.min(chunkSize, audioChunk.length - offset);
                            byte[] piece = new byte[len];
                            System.arraycopy(audioChunk, offset, piece, 0, len);

                            if (recognizer.acceptWaveForm(piece, len)) {
                                String result = recognizer.getResult();
                                System.out.println("[Vosk result]: " + result);
                                handleResult(result);
                            } else {
                                String partial = recognizer.getPartialResult();
                                // Show partial results LIVE in the transcript
                                try {
                                    JsonObject obj = JsonParser.parseString(partial).getAsJsonObject();
                                    if (obj.has("partial")) {
                                        String p = obj.get("partial").getAsString().trim();
                                        if (!p.isEmpty() && p.length() > 3) {
                                            statusCallback.accept("▸ " + p);
                                        }
                                    }
                                } catch (Exception ignored) {}
                            }
                            offset += len;
                        }

                        // Get any final result
                        String finalResult = recognizer.getFinalResult();
                        System.out.println("[Vosk final]: " + finalResult);
                        handleResult(finalResult);
                    }
                }
            } catch (Exception e) {
                statusCallback.accept("[Transcriber error: " + e.getMessage() + "]");
            }
        }, "Transcriber");
        thread.setDaemon(true);
        thread.start();
    }

    private void handleResult(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            if (obj.has("text")) {
                String text = obj.get("text").getAsString().trim();
                if (!text.isEmpty()) {
                    textCallback.accept(text);
                }
            }
        } catch (Exception e) {
            System.err.println("[Vosk parse error]: " + e.getMessage());
        }
    }

    public void stop() {
        // BUG-004 fix: set running=false first, wait for thread to exit, THEN close model
        running = false;
        if (thread != null) {
            try {
                thread.join(5000); // wait up to 5 seconds for thread to finish
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        if (model != null) {
            model.close();
            model = null;
        }
    }
}
