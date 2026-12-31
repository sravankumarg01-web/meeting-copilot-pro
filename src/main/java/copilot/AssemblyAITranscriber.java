package copilot;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import okhttp3.*;
import okio.ByteString;

import java.util.Base64;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Real-time speech-to-text using AssemblyAI's WebSocket streaming API.
 * Very high accuracy. 100 hours free on signup.
 *
 * Flow: Get temp token -> Connect WebSocket -> Send base64 audio -> Receive transcripts
 */
public class AssemblyAITranscriber {

    private static final String TOKEN_URL = "https://api.assemblyai.com/v2/realtime/token";
    private static final String WS_URL = "wss://streaming.assemblyai.com/v3/ws?sample_rate=16000&speech_model=assemblyai-stt-3-7-realtime";

    private final BlockingQueue<byte[]> audioQueue;
    private final Consumer<String> textCallback;
    private final Consumer<String> statusCallback;
    private final String apiKey;
    private volatile boolean running = false;
    private WebSocket webSocket;
    private Thread senderThread;
    private final OkHttpClient client;

    public AssemblyAITranscriber(BlockingQueue<byte[]> audioQueue,
                                 Consumer<String> textCallback,
                                 Consumer<String> statusCallback,
                                 String apiKey) {
        this.audioQueue = audioQueue;
        this.textCallback = textCallback;
        this.statusCallback = statusCallback;
        this.apiKey = apiKey;
        this.client = new OkHttpClient.Builder()
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .build();
    }

    public void start() {
        running = true;
        new Thread(this::connect, "AssemblyAI-Connect").start();
    }

    private void connect() {
        try {
            // Connect directly to WebSocket with API key as token parameter
            statusCallback.accept("[Connecting to AssemblyAI...]");

            String wsUrl = WS_URL;
            Request wsReq = new Request.Builder()
                    .url(wsUrl)
                    .addHeader("Authorization", apiKey)
                    .build();

            webSocket = client.newWebSocket(wsReq, new WebSocketListener() {
                @Override
                public void onOpen(WebSocket ws, Response response) {
                    statusCallback.accept("[AssemblyAI connected [OK]  -- speak now!]");
                    startAudioSender(ws);
                }

                @Override
                public void onMessage(WebSocket ws, String text) {
                    System.out.println("[AssemblyAI msg]: " + (text.length() > 200 ? text.substring(0, 200) + "..." : text));
                    handleMessage(text);
                }

                @Override
                public void onFailure(WebSocket ws, Throwable t, Response response) {
                    if (running) {
                        statusCallback.accept("[AssemblyAI error: " + t.getMessage() + "]");
                        System.err.println("[AssemblyAI WS failure]: " + t);
                    }
                }

                @Override
                public void onClosed(WebSocket ws, int code, String reason) {
                    if (running) {
                        statusCallback.accept("[AssemblyAI disconnected]");
                    }
                }
            });

        } catch (Exception e) {
            statusCallback.accept("[AssemblyAI connection failed: " + e.getMessage() + "]");
        }
    }

    private void startAudioSender(WebSocket ws) {
        senderThread = new Thread(() -> {
            int chunksSent = 0;
            // AssemblyAI v3 wants chunks between 20-1000ms
            // At 16kHz 16-bit mono: 1 second = 32000 bytes
            // 100ms = 3200 bytes -- very fast chunk size for real-time
            int maxChunkBytes = 3200;

            while (running) {
                try {
                    byte[] bigChunk = audioQueue.poll(200, TimeUnit.MILLISECONDS);
                    if (bigChunk != null && running) {
                        // Split big chunks into smaller ones for AssemblyAI
                        int offset = 0;
                        while (offset < bigChunk.length && running) {
                            int len = Math.min(maxChunkBytes, bigChunk.length - offset);
                            byte[] smallChunk = new byte[len];
                            System.arraycopy(bigChunk, offset, smallChunk, 0, len);
                            ws.send(ByteString.of(smallChunk));
                            offset += len;
                            chunksSent++;
                        }
                        if (chunksSent <= 10) {
                            System.out.println("[AssemblyAI] Sent " + chunksSent + " small chunks from " + bigChunk.length + " bytes");
                        }
                    }
                } catch (InterruptedException e) {
                    break;
                }
            }
            System.out.println("[AssemblyAI] Total chunks sent: " + chunksSent);
        }, "AssemblyAI-Sender");
        senderThread.setDaemon(true);
        senderThread.start();
    }

    private void handleMessage(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String type = obj.has("type") ? obj.get("type").getAsString() : "";

            if ("Turn".equalsIgnoreCase(type) || "turn".equals(type)) {
                boolean endOfTurn = obj.has("end_of_turn") && obj.get("end_of_turn").getAsBoolean();
                String text = obj.has("transcript") ? obj.get("transcript").getAsString().trim() : "";
                if (!text.isEmpty()) {
                    if (endOfTurn) {
                        textCallback.accept(text);
                    } else {
                        // Show interim results as live partial text
                        statusCallback.accept("▸ " + text);
                    }
                }
            } else if ("Begin".equalsIgnoreCase(type)) {
                // connected successfully
            } else if ("Error".equalsIgnoreCase(type)) {
                String error = obj.has("error") ? obj.get("error").getAsString() : "Unknown error";
                statusCallback.accept("[AssemblyAI: " + error + "]");
            }
        } catch (Exception e) {
            System.err.println("[AssemblyAI parse error]: " + e.getMessage());
        }
    }

    public void stop() {
        running = false;
        if (webSocket != null) {
            try {
                // Send terminate message
                JsonObject terminate = new JsonObject();
                terminate.addProperty("terminate_session", true);
                webSocket.send(terminate.toString());
                webSocket.close(1000, "Done");
            } catch (Exception ignored) {
            }
        }
    }
}
