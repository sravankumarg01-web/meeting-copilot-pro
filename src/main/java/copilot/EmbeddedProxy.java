package copilot;

import com.google.gson.*;
import io.javalin.Javalin;
import io.javalin.http.Context;
import okhttp3.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Embedded OpenAI-compatible proxy server -- replaces the Node.js FreeLLMAPI.
 *
 * Runs on localhost:3001 and provides:
 *  - POST /v1/chat/completions (routes to best available provider)
 *  - GET  /v1/models (lists available models)
 *  - GET  / (simple status page with key management)
 *
 * Supports providers: OpenAI, Gemini, Claude, Groq, Ollama
 * Models: "auto" (fast, picks best available), "fusion" (multi-model + judge)
 */
public class EmbeddedProxy {

    private static final int PORT = 3001;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path KEYS_FILE = Path.of(System.getProperty("user.home"),
            ".meeting-copilot", "proxy-keys.json");

    private static EmbeddedProxy instance;

    private Javalin app;
    private final OkHttpClient http;
    private final Map<String, String> providerKeys = new ConcurrentHashMap<>();

    // Provider endpoints
    private static final String OPENAI_URL = "https://api.openai.com/v1/chat/completions";
    private static final String GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent";
    private static final String CLAUDE_URL = "https://api.anthropic.com/v1/messages";
    private static final String GROQ_URL = "https://api.groq.com/openai/v1/chat/completions";
    private static final String OLLAMA_URL = "http://localhost:11434/api/chat";

    // Provider priority: FreeLLMAPI remote first (free tokens), then local keys
    private static final String[] AUTO_PRIORITY = {"freellmapi", "groq", "gemini", "openai", "claude", "ollama"};

    public EmbeddedProxy() {
        this.http = createHttpClient();
        instance = this;
        loadKeys();
    }

    /**
     * Create OkHttpClient that trusts all certificates.
     * Needed for corporate environments with SSL-intercepting proxies/firewalls.
     */
    private static OkHttpClient createHttpClient() {
        try {
            // Trust all certificates (corporate proxy/firewall compatibility)
            javax.net.ssl.TrustManager[] trustAll = new javax.net.ssl.TrustManager[]{
                new javax.net.ssl.X509TrustManager() {
                    public void checkClientTrusted(java.security.cert.X509Certificate[] chain, String authType) {}
                    public void checkServerTrusted(java.security.cert.X509Certificate[] chain, String authType) {}
                    public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
                }
            };
            javax.net.ssl.SSLContext sslContext = javax.net.ssl.SSLContext.getInstance("TLS");
            sslContext.init(null, trustAll, new java.security.SecureRandom());

            return new OkHttpClient.Builder()
                    .sslSocketFactory(sslContext.getSocketFactory(), (javax.net.ssl.X509TrustManager) trustAll[0])
                    .hostnameVerifier((hostname, session) -> true)
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(120, TimeUnit.SECONDS)
                    .writeTimeout(30, TimeUnit.SECONDS)
                    .build();
        } catch (Exception e) {
            System.err.println("[Proxy] SSL setup failed, using default client: " + e.getMessage());
            return new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(120, TimeUnit.SECONDS)
                    .writeTimeout(30, TimeUnit.SECONDS)
                    .build();
        }
    }

    /** Get the singleton instance. */
    public static EmbeddedProxy getInstance() {
        return instance;
    }

    /**
     * Set a provider key programmatically (called from the app's Keys dialog).
     * Valid provider names: openai, gemini, claude, groq
     */
    public void setProviderKey(String provider, String key) {
        if (key == null || key.trim().isEmpty()) {
            providerKeys.remove(provider.toLowerCase());
        } else {
            providerKeys.put(provider.toLowerCase(), key.trim());
        }
        saveKeys();
    }

    /** Get a provider key. */
    public String getProviderKey(String provider) {
        return providerKeys.getOrDefault(provider.toLowerCase(), "");
    }

    public void start() {
        app = Javalin.create(config -> {
            config.showJavalinBanner = false;
        });

        // OpenAI-compatible chat completions
        app.post("/v1/chat/completions", this::handleChatCompletion);

        // Model listing
        app.get("/v1/models", this::handleListModels);

        // Key management API
        app.get("/api/keys", this::handleGetKeys);
        app.post("/api/keys", this::handleSetKeys);

        // Status / web UI
        app.get("/", ctx -> ctx.html(getStatusPage()));

        // Health check
        app.get("/api/ping", ctx -> ctx.json(Map.of("status", "ok")));

        try {
            app.start(PORT);
            System.out.println("[Proxy] Built-in AI proxy running on http://localhost:" + PORT);
        } catch (Exception e) {
            System.err.println("[Proxy] Failed to start on port " + PORT + ": " + e.getMessage());
        }
    }

    public void stop() {
        if (app != null) {
            try { app.stop(); } catch (Exception ignored) {}
        }
    }

    // -- Chat Completions Handler -------------------------------------

    private void handleChatCompletion(Context ctx) {
        try {
            JsonObject request = JsonParser.parseString(ctx.body()).getAsJsonObject();
            String model = request.has("model") ? request.get("model").getAsString() : "auto";
            JsonArray messages = request.getAsJsonArray("messages");

            if (messages == null || messages.isEmpty()) {
                ctx.status(400).json(errorResponse("messages array is required"));
                return;
            }

            // Retry up to 3 times with backoff for rate-limited providers
            String response = null;
            int maxRetries = 3;
            for (int attempt = 1; attempt <= maxRetries; attempt++) {
                if ("fusion".equalsIgnoreCase(model)) {
                    response = handleFusion(request, messages);
                } else {
                    response = handleAuto(request, messages);
                }

                if (response != null) break;

                if (attempt < maxRetries) {
                    System.out.println("[Proxy] All providers failed, retrying in " + (attempt * 3) + "s (attempt " + attempt + "/" + maxRetries + ")");
                    Thread.sleep(attempt * 3000L); // 3s, 6s backoff
                }
            }

            if (response != null) {
                ctx.contentType("application/json").result(response);
            } else {
                ctx.status(503).json(errorResponse(
                        "All AI providers are rate-limited or unavailable. Try again in a few seconds."));
            }
        } catch (Exception e) {
            System.err.println("[Proxy] Error in chat completion: " + e.getMessage());
            e.printStackTrace();
            ctx.status(500).json(errorResponse("Internal error: " + e.getMessage()));
        }
    }

    /**
     * Auto mode: try providers in priority order, return first success.
     */
    private String handleAuto(JsonObject request, JsonArray messages) {
        for (String provider : AUTO_PRIORITY) {
            try {
                String result = callProvider(provider, request, messages);
                if (result != null) {
                    System.out.println("[Proxy] Auto: success via " + provider);
                    return result;
                }
            } catch (Exception e) {
                System.err.println("[Proxy] Auto: " + provider + " failed: " + e.getMessage());
            }
        }
        System.err.println("[Proxy] Auto: ALL providers failed. Available keys: " + providerKeys.keySet());
        return null;
    }

    /**
     * Fusion mode: call top 3 available providers in parallel,
     * then use the best-available provider as judge to synthesize.
     */
    private String handleFusion(JsonObject request, JsonArray messages) {
        List<String> availableProviders = new ArrayList<>();
        for (String p : AUTO_PRIORITY) {
            if (isProviderAvailable(p)) availableProviders.add(p);
        }

        if (availableProviders.isEmpty()) return null;
        if (availableProviders.size() == 1) return handleAuto(request, messages);

        // Call up to 3 providers in parallel
        int panelSize = Math.min(3, availableProviders.size());
        ExecutorService executor = Executors.newFixedThreadPool(panelSize);
        List<Future<String>> futures = new ArrayList<>();
        List<String> panelProviders = availableProviders.subList(0, panelSize);

        for (String provider : panelProviders) {
            futures.add(executor.submit(() -> {
                try {
                    return callProvider(provider, request, messages);
                } catch (Exception e) {
                    return null;
                }
            }));
        }

        // Collect responses
        List<String> responses = new ArrayList<>();
        List<String> respondedProviders = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) {
            try {
                String result = futures.get(i).get(60, TimeUnit.SECONDS);
                if (result != null) {
                    // Extract the answer text from the OpenAI response
                    JsonObject parsed = JsonParser.parseString(result).getAsJsonObject();
                    JsonArray choices = parsed.getAsJsonArray("choices");
                    if (choices != null && !choices.isEmpty()) {
                        String content = choices.get(0).getAsJsonObject()
                                .getAsJsonObject("message").get("content").getAsString();
                        responses.add(content);
                        respondedProviders.add(panelProviders.get(i));
                    }
                }
            } catch (Exception ignored) {}
        }
        executor.shutdown();

        if (responses.isEmpty()) return null;
        if (responses.size() == 1) {
            return buildOpenAIResponse(responses.get(0), "fusion");
        }

        // Judge: ask the best provider to synthesize
        String judgeProvider = availableProviders.get(0);
        String judgePrompt = buildJudgePrompt(messages, responses, respondedProviders);

        JsonObject judgeRequest = new JsonObject();
        judgeRequest.addProperty("model", "auto");
        judgeRequest.addProperty("temperature", 0.2);
        judgeRequest.addProperty("max_tokens",
                request.has("max_tokens") ? request.get("max_tokens").getAsInt() : 2000);
        JsonArray judgeMessages = new JsonArray();
        JsonObject sys = new JsonObject();
        sys.addProperty("role", "system");
        sys.addProperty("content", "You are a judge. Synthesize the best answer from multiple AI responses. "
                + "Pick the most accurate and complete parts from each. Output ONLY the final synthesized answer.");
        judgeMessages.add(sys);
        JsonObject usr = new JsonObject();
        usr.addProperty("role", "user");
        usr.addProperty("content", judgePrompt);
        judgeMessages.add(usr);

        try {
            String judgeResult = callProvider(judgeProvider, judgeRequest, judgeMessages);
            if (judgeResult != null) {
                JsonObject parsed = JsonParser.parseString(judgeResult).getAsJsonObject();
                JsonArray choices = parsed.getAsJsonArray("choices");
                if (choices != null && !choices.isEmpty()) {
                    String content = choices.get(0).getAsJsonObject()
                            .getAsJsonObject("message").get("content").getAsString();
                    return buildOpenAIResponse(content, "fusion");
                }
            }
        } catch (Exception ignored) {}

        // Fallback: return the first response
        return buildOpenAIResponse(responses.get(0), "fusion");
    }

    private String buildJudgePrompt(JsonArray messages, List<String> responses, List<String> providers) {
        StringBuilder sb = new StringBuilder();
        // Include original question
        for (int i = messages.size() - 1; i >= 0; i--) {
            JsonObject msg = messages.get(i).getAsJsonObject();
            if ("user".equals(msg.get("role").getAsString())) {
                sb.append("QUESTION:\n").append(msg.get("content").getAsString()).append("\n\n");
                break;
            }
        }
        for (int i = 0; i < responses.size(); i++) {
            sb.append("RESPONSE ").append(i + 1).append(" (").append(providers.get(i)).append("):\n");
            sb.append(responses.get(i)).append("\n\n");
        }
        sb.append("Synthesize the best possible answer from these responses.");
        return sb.toString();
    }

    // -- Provider Calling --------------------------------------------

    private String callProvider(String provider, JsonObject request, JsonArray messages) throws Exception {
        return switch (provider.toLowerCase()) {
            case "freellmapi" -> callFreeLLMAPIRemote(request, messages);
            case "openai" -> callOpenAI(request, messages);
            case "gemini" -> callGemini(request, messages);
            case "claude" -> callClaude(request, messages);
            case "groq" -> callGroq(request, messages);
            case "ollama" -> callOllama(request, messages);
            default -> null;
        };
    }

    private boolean isProviderAvailable(String provider) {
        return switch (provider.toLowerCase()) {
            case "freellmapi" -> providerKeys.containsKey("freellmapi") && !providerKeys.get("freellmapi").isEmpty();
            case "openai" -> providerKeys.containsKey("openai");
            case "gemini" -> providerKeys.containsKey("gemini");
            case "claude" -> providerKeys.containsKey("claude");
            case "groq" -> providerKeys.containsKey("groq");
            case "ollama" -> true;
            default -> false;
        };
    }

    /**
     * Call the REAL FreeLLMAPI remote server (their hosted infrastructure).
     * Uses the user's FreeLLMAPI key to access their free model pool.
     * This is the primary route -- local keys are fallback.
     */
    private String callFreeLLMAPIRemote(JsonObject request, JsonArray messages) throws Exception {
        String key = providerKeys.get("freellmapi");
        if (key == null || key.isEmpty()) return null;

        // The real FreeLLMAPI server URL (user enters their own FreeLLMAPI key)
        String freellmUrl = providerKeys.getOrDefault("freellmapi_url", "http://localhost:3001");
        // If the key looks like a real API key (not our embedded key), try the hosted FreeLLMAPI
        if (key.equals("embedded-proxy-key")) return null; // skip, it's our own proxy

        String url = freellmUrl + "/v1/chat/completions";
        JsonObject body = new JsonObject();
        body.addProperty("model", "auto");
        body.add("messages", messages);
        body.addProperty("max_tokens", getMaxTokens(request));
        body.addProperty("temperature", getTemperature(request));

        Request req = new Request.Builder().url(url)
                .addHeader("Authorization", "Bearer " + key)
                .post(RequestBody.create(body.toString(), MediaType.parse("application/json")))
                .build();
        try (Response resp = http.newCall(req).execute()) {
            if (resp.isSuccessful() && resp.body() != null) {
                return resp.body().string();
            } else if (resp.body() != null) {
                String errBody = resp.body().string();
                System.err.println("[Proxy] FreeLLMAPI remote HTTP " + resp.code() + ": " + errBody.substring(0, Math.min(200, errBody.length())));
                throw new Exception("FreeLLMAPI remote HTTP " + resp.code());
            }
        }
        return null;
    }

    private String callOpenAI(JsonObject request, JsonArray messages) throws Exception {
        String key = providerKeys.get("openai");
        if (key == null || key.isEmpty()) return null;

        JsonObject body = new JsonObject();
        body.addProperty("model", "gpt-4o-mini");
        body.add("messages", messages);
        body.addProperty("max_tokens", getMaxTokens(request));
        body.addProperty("temperature", getTemperature(request));

        Request req = new Request.Builder().url(OPENAI_URL)
                .addHeader("Authorization", "Bearer " + key)
                .post(RequestBody.create(body.toString(), MediaType.parse("application/json")))
                .build();
        try (Response resp = http.newCall(req).execute()) {
            if (resp.isSuccessful() && resp.body() != null) {
                return resp.body().string();
            }
        }
        return null;
    }

    private String callGemini(JsonObject request, JsonArray messages) throws Exception {
        String key = providerKeys.get("gemini");
        if (key == null || key.isEmpty()) return null;

        // Convert OpenAI messages to Gemini format
        JsonObject body = new JsonObject();
        JsonArray contents = new JsonArray();
        String systemPrompt = null;

        for (JsonElement msgEl : messages) {
            JsonObject msg = msgEl.getAsJsonObject();
            String role = msg.get("role").getAsString();
            String content = msg.get("content").getAsString();

            if ("system".equals(role)) {
                systemPrompt = content;
                continue;
            }

            JsonObject part = new JsonObject();
            part.addProperty("role", "user".equals(role) ? "user" : "model");
            JsonArray parts = new JsonArray();
            JsonObject textPart = new JsonObject();
            textPart.addProperty("text", content);
            parts.add(textPart);
            part.add("parts", parts);
            contents.add(part);
        }
        body.add("contents", contents);

        if (systemPrompt != null) {
            JsonObject sysInstruction = new JsonObject();
            JsonArray sysParts = new JsonArray();
            JsonObject sysText = new JsonObject();
            sysText.addProperty("text", systemPrompt);
            sysParts.add(sysText);
            sysInstruction.add("parts", sysParts);
            body.add("systemInstruction", sysInstruction);
        }

        JsonObject genConfig = new JsonObject();
        genConfig.addProperty("maxOutputTokens", getMaxTokens(request));
        genConfig.addProperty("temperature", getTemperature(request));
        body.add("generationConfig", genConfig);

        String url = GEMINI_URL + "?key=" + key;
        Request req = new Request.Builder().url(url)
                .post(RequestBody.create(body.toString(), MediaType.parse("application/json")))
                .build();
        try (Response resp = http.newCall(req).execute()) {
            if (resp.isSuccessful() && resp.body() != null) {
                JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                JsonArray candidates = data.getAsJsonArray("candidates");
                if (candidates != null && !candidates.isEmpty()) {
                    String text = candidates.get(0).getAsJsonObject()
                            .getAsJsonObject("content").getAsJsonArray("parts")
                            .get(0).getAsJsonObject().get("text").getAsString();
                    return buildOpenAIResponse(text, "gemini-3.8-flash");
                }
            } else if (resp.body() != null) {
                String errBody = resp.body().string();
                System.err.println("[Proxy] Gemini HTTP " + resp.code() + ": " + errBody);
                throw new Exception("Gemini HTTP " + resp.code() + ": " + errBody.substring(0, Math.min(200, errBody.length())));
            }
        }
        return null;
    }

    private String callClaude(JsonObject request, JsonArray messages) throws Exception {
        String key = providerKeys.get("claude");
        if (key == null || key.isEmpty()) return null;

        // Convert to Anthropic format
        JsonObject body = new JsonObject();
        body.addProperty("model", "claude-sonnet-4-20250514");
        body.addProperty("max_tokens", getMaxTokens(request));

        JsonArray claudeMessages = new JsonArray();
        for (JsonElement msgEl : messages) {
            JsonObject msg = msgEl.getAsJsonObject();
            String role = msg.get("role").getAsString();
            if ("system".equals(role)) {
                body.addProperty("system", msg.get("content").getAsString());
                continue;
            }
            JsonObject cm = new JsonObject();
            cm.addProperty("role", role);
            cm.addProperty("content", msg.get("content").getAsString());
            claudeMessages.add(cm);
        }
        body.add("messages", claudeMessages);

        Request req = new Request.Builder().url(CLAUDE_URL)
                .addHeader("x-api-key", key)
                .addHeader("anthropic-version", "2023-06-01")
                .post(RequestBody.create(body.toString(), MediaType.parse("application/json")))
                .build();
        try (Response resp = http.newCall(req).execute()) {
            if (resp.isSuccessful() && resp.body() != null) {
                JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                JsonArray content = data.getAsJsonArray("content");
                if (content != null && !content.isEmpty()) {
                    String text = content.get(0).getAsJsonObject().get("text").getAsString();
                    return buildOpenAIResponse(text, "claude-sonnet-4");
                }
            }
        }
        return null;
    }

    private String callGroq(JsonObject request, JsonArray messages) throws Exception {
        String key = providerKeys.get("groq");
        if (key == null || key.isEmpty()) return null;

        JsonObject body = new JsonObject();
        body.addProperty("model", "openai/gpt-oss-120b");
        body.add("messages", messages);
        body.addProperty("max_tokens", getMaxTokens(request));
        body.addProperty("temperature", getTemperature(request));

        Request req = new Request.Builder().url(GROQ_URL)
                .addHeader("Authorization", "Bearer " + key)
                .post(RequestBody.create(body.toString(), MediaType.parse("application/json")))
                .build();
        try (Response resp = http.newCall(req).execute()) {
            if (resp.isSuccessful() && resp.body() != null) {
                return resp.body().string();
            } else if (resp.body() != null) {
                String errBody = resp.body().string();
                System.err.println("[Proxy] Groq HTTP " + resp.code() + ": " + errBody);
                throw new Exception("Groq HTTP " + resp.code());
            }
        }
        return null;
    }

    private String callOllama(JsonObject request, JsonArray messages) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("model", "llama3.2");
        body.add("messages", messages);
        body.addProperty("stream", false);

        Request req = new Request.Builder().url(OLLAMA_URL)
                .post(RequestBody.create(body.toString(), MediaType.parse("application/json")))
                .build();
        try (Response resp = http.newCall(req).execute()) {
            if (resp.isSuccessful() && resp.body() != null) {
                JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                if (data.has("message")) {
                    String text = data.getAsJsonObject("message").get("content").getAsString();
                    return buildOpenAIResponse(text, "llama3.2");
                }
            }
        }
        return null;
    }

    // -- Helpers ------------------------------------------------------

    private int getMaxTokens(JsonObject request) {
        return request.has("max_tokens") ? request.get("max_tokens").getAsInt() : 2000;
    }

    private double getTemperature(JsonObject request) {
        return request.has("temperature") ? request.get("temperature").getAsDouble() : 0.3;
    }

    private String buildOpenAIResponse(String content, String model) {
        JsonObject response = new JsonObject();
        response.addProperty("id", "chatcmpl-" + System.currentTimeMillis());
        response.addProperty("object", "chat.completion");
        response.addProperty("created", System.currentTimeMillis() / 1000);
        response.addProperty("model", model);

        JsonArray choices = new JsonArray();
        JsonObject choice = new JsonObject();
        choice.addProperty("index", 0);
        JsonObject message = new JsonObject();
        message.addProperty("role", "assistant");
        message.addProperty("content", content);
        choice.add("message", message);
        choice.addProperty("finish_reason", "stop");
        choices.add(choice);
        response.add("choices", choices);

        JsonObject usage = new JsonObject();
        usage.addProperty("prompt_tokens", 0);
        usage.addProperty("completion_tokens", 0);
        usage.addProperty("total_tokens", 0);
        response.add("usage", usage);

        return response.toString();
    }

    private Map<String, Object> errorResponse(String message) {
        return Map.of("error", Map.of("message", message, "type", "server_error"));
    }

    // -- Model Listing ------------------------------------------------

    private void handleListModels(Context ctx) {
        JsonArray models = new JsonArray();

        JsonObject autoModel = new JsonObject();
        autoModel.addProperty("id", "auto");
        autoModel.addProperty("object", "model");
        autoModel.addProperty("owned_by", "meeting-copilot");
        autoModel.addProperty("name", "Auto (picks best available provider)");
        models.add(autoModel);

        JsonObject fusionModel = new JsonObject();
        fusionModel.addProperty("id", "fusion");
        fusionModel.addProperty("object", "model");
        fusionModel.addProperty("owned_by", "meeting-copilot");
        fusionModel.addProperty("name", "Fusion (multi-model + judge synthesis)");
        models.add(fusionModel);

        ctx.json(Map.of("object", "list", "data", GSON.fromJson(models, List.class)));
    }

    // -- Key Management -----------------------------------------------

    private void handleGetKeys(Context ctx) {
        Map<String, String> maskedKeys = new HashMap<>();
        providerKeys.forEach((k, v) -> maskedKeys.put(k,
                v.length() > 8 ? v.substring(0, 4) + "..." + v.substring(v.length() - 4) : "****"));
        ctx.json(maskedKeys);
    }

    private void handleSetKeys(Context ctx) {
        try {
            JsonObject body = JsonParser.parseString(ctx.body()).getAsJsonObject();
            body.entrySet().forEach(e -> {
                String val = e.getValue().getAsString().trim();
                if (val.isEmpty()) {
                    providerKeys.remove(e.getKey());
                } else {
                    providerKeys.put(e.getKey(), val);
                }
            });
            saveKeys();
            ctx.json(Map.of("status", "ok", "message", "Keys saved"));
        } catch (Exception e) {
            ctx.status(400).json(errorResponse("Invalid request: " + e.getMessage()));
        }
    }

    private void loadKeys() {
        try {
            if (Files.exists(KEYS_FILE)) {
                String json = Files.readString(KEYS_FILE);
                JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
                obj.entrySet().forEach(e -> providerKeys.put(e.getKey(), e.getValue().getAsString()));
                System.out.println("[Proxy] Loaded " + providerKeys.size() + " provider keys");
            }
        } catch (Exception e) {
            System.err.println("[Proxy] Failed to load keys: " + e.getMessage());
        }
    }

    private void saveKeys() {
        try {
            Files.createDirectories(KEYS_FILE.getParent());
            JsonObject obj = new JsonObject();
            providerKeys.forEach(obj::addProperty);
            Files.writeString(KEYS_FILE, GSON.toJson(obj));
        } catch (Exception e) {
            System.err.println("[Proxy] Failed to save keys: " + e.getMessage());
        }
    }

    /**
     * Returns the unified API key for LLMAnalyzer to use.
     * For the embedded proxy, any non-empty string works as Bearer token.
     */
    public String getUnifiedKey() {
        return "embedded-proxy-key";
    }

    // -- Status Page --------------------------------------------------

    private String getStatusPage() {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html><head><title>MeetingCopilot AI Proxy</title>");
        sb.append("<style>body{font-family:system-ui;background:#0f0f19;color:#e8eaed;max-width:600px;margin:40px auto;padding:20px}");
        sb.append("h1{color:#a78bfa}input{width:100%;padding:8px;margin:4px 0 12px;background:#1e1e32;color:#e8eaed;border:1px solid #333;border-radius:4px}");
        sb.append("button{background:#4ade80;color:#0f0f19;padding:10px 24px;border:none;border-radius:6px;cursor:pointer;font-weight:bold}");
        sb.append(".status{padding:4px 8px;border-radius:4px;font-size:12px}");
        sb.append(".ok{background:#22543d;color:#4ade80}.no{background:#742a2a;color:#f87171}</style></head><body>");
        sb.append("<h1>MeetingCopilot AI Proxy</h1>");
        sb.append("<p>Built-in proxy -- no Node.js needed. Enter your AI provider keys below.</p>");
        sb.append("<form id='f'>");

        String[] providers = {"openai", "gemini", "claude", "groq"};
        String[] labels = {"OpenAI API Key", "Google Gemini API Key", "Anthropic Claude API Key", "Groq API Key"};
        for (int i = 0; i < providers.length; i++) {
            String val = providerKeys.getOrDefault(providers[i], "");
            String status = val.isEmpty() ? "<span class='status no'>Not set</span>"
                    : "<span class='status ok'>Active</span>";
            sb.append("<label>").append(labels[i]).append(" ").append(status).append("</label>");
            sb.append("<input name='").append(providers[i]).append("' type='password' placeholder='sk-...' value='").append(val).append("'>");
        }

        sb.append("<button type='submit'>Save Keys</button></form>");
        sb.append("<script>document.getElementById('f').onsubmit=async e=>{e.preventDefault();");
        sb.append("const d={};new FormData(e.target).forEach((v,k)=>d[k]=v);");
        sb.append("await fetch('/api/keys',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(d)});");
        sb.append("location.reload()}</script></body></html>");
        return sb.toString();
    }
}
