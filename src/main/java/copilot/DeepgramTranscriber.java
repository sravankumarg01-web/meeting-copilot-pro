package copilot;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import okhttp3.*;
import okio.ByteString;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Real-time speech-to-text using Deepgram's WebSocket streaming API.
 * Free tier: 200 minutes/month. Much more accurate than Vosk.
 *
 * Protocol: wss://api.deepgram.com/v1/listen
 * Send raw audio bytes, receive JSON transcripts.
 */
public class DeepgramTranscriber {

    private static final String WS_URL =
            "wss://api.deepgram.com/v1/listen"
                    + "?encoding=linear16&sample_rate=16000&channels=1"
                    + "&model=nova-3"
                    + "&smart_format=true"
                    + "&punctuate=true"
                    + "&interim_results=true"
                    + "&endpointing=300"
                    + "&utterance_end_ms=1500";

    private final BlockingQueue<byte[]> audioQueue;
    private final Consumer<String> textCallback;
    private final Consumer<String> statusCallback;
    private final String apiKey;
    private volatile boolean running = false;
    private WebSocket webSocket;
    private Thread senderThread;
    private final OkHttpClient client;

    public DeepgramTranscriber(BlockingQueue<byte[]> audioQueue,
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
        statusCallback.accept("[Connecting to Deepgram...]");

        Request request = new Request.Builder()
                .url(WS_URL)
                .addHeader("Authorization", "Token " + apiKey)
                .build();

        webSocket = client.newWebSocket(request, new WebSocketListener() {
            @Override
            public void onOpen(WebSocket ws, Response response) {
                statusCallback.accept("[Deepgram connected [OK]  -- speak now!]");
                startAudioSender(ws);
            }

            @Override
            public void onMessage(WebSocket ws, String text) {
                handleMessage(text);
            }

            @Override
            public void onFailure(WebSocket ws, Throwable t, Response response) {
                if (running) {
                    statusCallback.accept("[Deepgram error: " + t.getMessage() + "]");
                    System.err.println("[Deepgram WS failure]: " + t);
                }
            }

            @Override
            public void onClosed(WebSocket ws, int code, String reason) {
                if (running) {
                    statusCallback.accept("[Deepgram disconnected]");
                }
            }
        });
    }

    private void startAudioSender(WebSocket ws) {
        senderThread = new Thread(() -> {
            while (running) {
                try {
                    byte[] chunk = audioQueue.poll(500, TimeUnit.MILLISECONDS);
                    if (chunk != null && running) {
                        ws.send(ByteString.of(chunk));
                    }
                } catch (InterruptedException e) {
                    break;
                }
            }
        }, "DeepgramSender");
        senderThread.setDaemon(true);
        senderThread.start();
    }

    private void handleMessage(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            if (!obj.has("channel")) return;

            JsonObject channel = obj.getAsJsonObject("channel");
            var alternatives = channel.getAsJsonArray("alternatives");
            if (alternatives == null || alternatives.isEmpty()) return;

            String transcript = alternatives.get(0).getAsJsonObject()
                    .get("transcript").getAsString().trim();
            boolean isFinal = obj.has("is_final") && obj.get("is_final").getAsBoolean();

            if (!transcript.isEmpty()) {
                if (isFinal) {
                    textCallback.accept(transcript);
                } else {
                    // Show interim results as live partial text
                    statusCallback.accept("▸ " + transcript);
                }
            }
        } catch (Exception e) {
            System.err.println("[Deepgram parse error]: " + e.getMessage());
        }
    }

    public void stop() {
        running = false;
        if (webSocket != null) {
            try {
                // Send close message per Deepgram protocol
                webSocket.send(ByteString.of(new byte[0]));
                webSocket.close(1000, "Done");
            } catch (Exception ignored) {
            }
        }
    }
}
