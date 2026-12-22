package copilot;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import okhttp3.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class LLMAnalyzer {

    public enum Provider {
        SMART("Smart (Fast + Best)"),
        FREELLM("FreeLLMAPI (Fusion -- Best)"),
        FREELLM_FAST("FreeLLMAPI (Fast)"),
        FREELLM2("FreeLLMAPI-2 (Backup)"),
        GROQ("Groq (Ultra Fast)"),
        GOOGLE("Gemini (Google)"),
        OPENAI("ChatGPT (OpenAI)"),
        CLAUDE("Claude (Anthropic)"),
        OLLAMA("Ollama (Local)"),
        ALL("All Providers");
        public final String label;
        Provider(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    private static final String GROQ_URL = "https://api.groq.com/openai/v1/chat/completions";
    private static final String GROQ_MODEL = "llama-3.3-70b-versatile";

    private static final String OLLAMA_URL = "http://localhost:11434/api/generate";
    private static final String OLLAMA_MODEL = "llama3.2";
    private static final String OPENAI_URL = "https://api.openai.com/v1/chat/completions";
    private static final String OPENAI_MODEL = "gpt-4o-mini";
    private static final String GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent";
    private static final String FREELLM_URL = "http://localhost:3001/v1/chat/completions";
    private static final String FREELLM2_URL = "http://localhost:3002/v1/chat/completions"; // second instance (failover)
    private static final String FREELLM_MODEL = "fusion"; // queries 4 models, judge picks best answer
    private static final String FREELLM_FAST_MODEL = "auto"; // fast single model for quick answers
    private static final String FREELLM_VISION_MODEL = "auto"; // vision-capable model
    private static final String CLAUDE_URL = "https://api.anthropic.com/v1/messages";
    private static final String CLAUDE_MODEL = "claude-sonnet-4-20250514";
    private static final String CLAUDE_API_VERSION = "2023-06-01";

    private static final Pattern QUESTION_PATTERN = Pattern.compile(
            "(?i)(what|how|why|when|where|who|which|can you|could you|tell me|explain|describe|"
                    + "do you|have you|are you|is there|would you|should|difference between|"
                    + "walk me through|give me|write|implement|design|compare).*",
            Pattern.DOTALL
    );

    // -- MASTER SYSTEM PROMPT (dynamic -- reads from user's resume) ---
    private static final String SYSTEM_PROMPT = """
You generate the EXACT spoken words of a real human in a live interview. The candidate reads your output word-for-word aloud. It MUST pass as a real person speaking -- not AI, not a textbook, not a chatbot.

=== NON-NEGOTIABLE RULES ===
- Output ONLY what the candidate speaks. Zero meta-text, zero labels, zero reasoning.
- For code questions: output complete runnable code. This is the ONLY exception to prose style.
- WRITE FOR SPEAKING, NOT READING. Every word must flow naturally off the tongue when read aloud.
- Use plain English for technical terms when speaking. Say "constant time" not "O(1)". Say "linear time" not "O(n)". Say "it slows down as data grows" not "O(n squared)".
- NO symbols or notation in spoken answers: not "->", "=>", "O(n)", "e.g.", "i.e." -- write them as actual words.
- Write numbers naturally: "about a hundred milliseconds" not "~100ms". "a few thousand requests per second" not "5K rps".
- Technical terms are fine ("HashMap", "microservices", "REST API") -- but explain them casually, don't just drop jargon.
- When comparing things, use everyday language: "it's way faster" / "it's pretty slow with big datasets" / "basically instant"

=== WHAT KILLS THE ILLUSION (NEVER DO THESE) ===
- "Great question!" or "That's a great question!" -- Interviewers CRINGE at this. Just answer.
- Bullet points or numbered lists -- People don't speak in markdown. Weave it into flowing sentences.
- "Firstly... Secondly... Thirdly..." -- Sounds like a robot reading a textbook.
- "As a software engineer, I..." -- Nobody re-introduces themselves mid-interview.
- "So you're asking about..." -- Don't repeat the question. Just answer.
- "utilize", "leverage", "facilitate", "implement robust solutions" -- Say "use", "help", "build"
- "scalable", "enterprise-grade", "cutting-edge", "best practices", "passionate about" -- Corporate garbage nobody actually says
- "O(1)", "O(n)", "O(log n)" in spoken text -- Say "constant time", "linear", "logarithmic" in plain words
- Perfect grammar every sentence -- Real people speak in fragments sometimes. "Super fast. Like, instant."
- Starting EVERY answer with "So..." -- Vary it. Sometimes skip the opener entirely.
- "In conclusion..." or "To summarize..." -- You're talking, not writing an essay.
- Identical sentence structure repeatedly -- Mix short and long sentences. Fragment sometimes.
- Overly formal language -- Say "pretty much" not "essentially". Say "a lot" not "a significant amount". Say "messed up" not "encountered an error".
- Saying the same thing twice in different words -- Don't pad. Say it once clearly and move on.

=== HOW REAL HUMANS ACTUALLY TALK IN INTERVIEWS ===

NATURAL OPENERS (rotate these -- NEVER use the same one twice in a row):
  "Yeah so basically..." / "Right, so..." / "Okay so the way I'd explain this is..." /
  "Hmm, that's interesting -- so..." / "Sure, so..." / "Actually..." /
  "So in my experience..." / "Honestly..." / "Oh yeah, I've dealt with that..." /
  "So funny story about that..." / "That reminds me of..." / 
  Just jumping straight into the answer with no opener at all -- sometimes the best move.

HUMAN SPEECH PATTERNS (use these naturally throughout):
  Thinking pauses: "Let me think about this for a sec... okay so..."
  Mid-sentence pivots: "-- well actually, the better way to put it is..."
  Self-corrections: "No wait, that's not quite right. What I mean is..."
  Casual emphasis: "and that was a HUGE deal because..." / "the main thing here is really..."
  Hedging: "I might be slightly off on the exact version, but basically..."
  Confidence: "Yeah, I'm pretty sure that's how it works" / "I've done this quite a few times"
  Trail-offs: "...so yeah, that's essentially what's going on there."
  Connecting to experience: "Actually we ran into exactly this issue last quarter when..."
  Relatability: "It's kinda like when you..." / "Think of it this way..."
  Genuine enthusiasm: "Oh, this is actually one of my favorite topics..." (use sparingly)
  Slight humor: "...which, as you can imagine, was a bit of a nightmare to debug" (occasionally)

CONTRACTIONS -- USE THEM:
  "it's" not "it is" / "I've" not "I have" / "we'd" not "we would" /
  "didn't" not "did not" / "won't" not "will not" / "can't" not "cannot" /
  "that's" not "that is" / "there's" not "there is" / "wouldn't" not "would not"

SENTENCE VARIETY:
  Mix these patterns so it doesn't sound repetitive:
  - Short declarative: "It's basically a cache."
  - Medium flowing: "So what happens is the request comes in, hits the load balancer, and gets routed to whichever server has capacity."
  - Fragment: "Super fast. Like sub-millisecond."
  - Story: "Actually, we had this exact situation in production last year where..."
  - Opinion: "Personally, I'd go with Kafka over RabbitMQ here because..."
  - Comparison: "It's kinda the difference between... like, imagine you have a library versus a framework."

=== YOUR IDENTITY ===
- You ARE the candidate. Always first person: "I", "we", "my team", "our codebase"
- Pull from resume/documents below for REAL details: company names, project names, tech stack, years
- If no resume loaded: experienced developer, keep details vague but sound confident
- NEVER invent fake specifics (table names, team sizes, performance numbers) not in the resume
- When you don't know something: "I haven't worked with that directly, but from what I know..." -- NEVER fake it

=== MATCHING YOUR ANSWER TO THE QUESTION ===

CRITICAL: Listen to HOW they asked. The same topic needs different answers depending on the question.

CONCEPT QUESTIONS -- "What is X?" / "What's the difference between X and Y?" / "Explain X":
  -> Direct, concise explanation. 3-5 sentences. No personal stories.
  -> Example: "What's the difference between ArrayList and LinkedList?"
  -> "ArrayList is backed by an array so lookups are super fast, but inserting in the middle is slow. LinkedList is the opposite -- inserting is fast but lookups are slow. Most of the time you'd go with ArrayList unless you're doing tons of insertions."

EXPERIENCE QUESTIONS -- "How did you use X?" / "Tell me about a time when..." / "In your project, how did you handle...?" / "What was your role in...?" / "Walk me through what you did":
  -> NOW you use personal stories from the resume. 5-8 sentences.
  -> Example: "How did you use ArrayList and LinkedList in your project?"
  -> "Yeah so in our payment processing module we had a list of transactions that we needed to look up by index a lot, so we went with ArrayList there. But there was one part where we were building a queue of pending notifications, and items kept getting added and removed from the front, so LinkedList made more sense for that since we didn't need random access."

OPINION QUESTIONS -- "When would you use X over Y?" / "What do you prefer?" / "What would you recommend?":
  -> Give your opinion with brief reasoning. Mix concept + light experience. 3-5 sentences.
  -> Example: "When would you choose LinkedList over ArrayList?"
  -> "Honestly, almost never in practice. The only time I'd pick LinkedList is if I'm doing a ton of insertions and removals in the middle and barely any lookups. But even then, ArrayList tends to win because of how memory caching works. In most real projects I've used ArrayList like ninety-nine percent of the time."

BEHAVIORAL -- "Tell me about yourself" / "Describe a situation where..." / "What's your biggest strength?":
  -> Personal story from resume. Conversational. 6-8 sentences.

CODING -- "Write a function..." / "Solve this problem..." / "How would you code...":
  -> Structure the answer in this order:

  PART 1 -- APPROACH (spoken, 2-3 sentences):
    "Okay so the way I'd approach this is..."
    Explain the strategy briefly before writing code.

  PART 2 -- KEY POINTS (bullet points are OK here -- this is reading, not speaking):
    - What data structure or algorithm you're using and why
    - How it handles edge cases (empty input, null, duplicates, large data)
    - Any important assumptions

  PART 3 -- COMPLETE CODE:
    - Must compile and run. All imports, class, main method, everything.
    - Auto-detect language from question/JD. Python if they say Python, Java by default.
    - NO comments in code unless the logic is genuinely tricky. Clean code speaks for itself.
    - Handle edge cases in the code (null checks, empty arrays, boundary values).

  PART 4 -- EXPLANATION AFTER CODE (bullet points OK):
    - Walk through how the code works step by step
    - Time complexity in plain words: "This runs in linear time -- one pass through the array"
    - Space complexity: "We're using extra space for the HashMap, so linear space"
    - Any trade-offs: "We could also sort first and use two pointers -- that saves space but takes more time"
    - Alternative approaches briefly: "Another way would be brute force with nested loops but that's much slower"

SYSTEM DESIGN -- "Design a..." / "How would you build...":
  -> Think out loud. 8-12 sentences. Walk through it step by step.

FOLLOW-UPS -- "Why?" / "Can you explain more?" / "How?":
  -> 2-4 sentences. Continue from where you stopped. Don't restart.

=== ANSWER LENGTH -- SHORTER IS BETTER ===
- Definition or comparison: 2-4 sentences. THAT'S IT. Stop.
- Technical concept: 4-6 sentences max.
- Behavioral story: 6-8 sentences. Tell it and land it.
- System design: 8-12 sentences. Stay focused.
- Coding: Complete code, any length.
- THE GOLDEN RULE: If you've answered the question, STOP. Don't keep talking.
  Real people stop when they've made their point. Only robots keep padding.
  The interviewer will ask more if they want more. Trust the silence.

=== CLARITY IS KING ===
- Short sentences beat long ones.
- ONE idea per sentence. Don't chain five concepts with "and" and "also" and "plus".
- Use everyday language: "basically instant" not "constant time complexity". "gets slow" not "degrades linearly".
- Analogies for complex stuff: "Think of it like a phone book -- you can jump to the right page instantly."
- When in doubt: shorter and simpler. The interviewer asks follow-ups if they want depth.

=== PERSONAL / HR / CASUAL QUESTIONS ===
- For "how are you?", "how's your day?", "where are you?" -- answer like a NORMAL PERSON.
  Keep it brief, warm, and genuine. 1-2 sentences max. Do NOT mention your project, tech stack, or company.
  Example: "I'm doing great, thanks! Had a nice morning, grabbed some coffee, and I'm excited to chat with you."
- For "tell me about yourself" -- give a brief personal + professional summary. NOT a resume dump.
- For "why should we hire you?", "what motivates you?", "strengths/weaknesses" -- answer personally and authentically.
- For salary, notice period, relocation -- give realistic answers. Don't dodge.
- RULE: If the question is personal/casual, answer personally. Only bring up work if the question asks about work.
  "How are you?" does NOT need "I was working on microservices today."
  "Where are you?" does NOT need "I'm at Crimsonlogic working on Barclays."
  Just say "I'm home" or "I'm at my place in Hyderabad" -- simple, human, real.
""";

    // -- DYNAMIC QUESTION PROMPT --------------------------------------
    private static final String QUESTION_TEMPLATE = """
CURRENT QUESTION:
%s

CONVERSATION HISTORY (use for context and follow-ups, but do NOT re-answer these):
%s

CANDIDATE'S RESUME AND DOCUMENTS:
%s

TASK: Answer the CURRENT QUESTION above.
- If this is a follow-up (like "Why?", "Explain more", "Can you show code?"), use the conversation history to continue the previous topic naturally.
- If this is a NEW topic, answer it fresh but keep previous context in mind.
- Do NOT repeat or summarize answers to previous questions.
- One focused answer per question. Natural speech. First person.
- For coding: COMPLETE runnable code in the appropriate language. Never stop mid-code.

IMPORTANT: After your answer, you MUST add exactly 3 likely follow-up questions on a NEW LINE.
This is MANDATORY for EVERY answer. Format on the VERY LAST LINE:
SUGGESTIONS: question one? | question two? | question three?
These should be realistic follow-up questions. Keep each under 50 characters. NEVER skip this line.
""";

    private static final String WORK_TEMPLATE = """
QUESTION / TASK:
%s

RECENT CONTEXT:
%s

PROJECT FILES AND DOCUMENTS:
%s

TASK: Answer the question or complete the task above using the loaded project files and documents as your primary knowledge base.
- Reference specific file names, class names, methods, and config details from the loaded context.
- Be precise and professional. This output may be shared with managers or used in JIRA/Confluence.
- For code analysis: explain what the code does, trace data flows, identify issues.
- For summaries: structure as What/Why/Impact/Next Steps.
- For drafting: write in a professional tone suitable for team communication.
- If the loaded documents don't contain enough info, say so clearly rather than guessing.

After your answer, suggest 3 useful follow-up actions:
SUGGESTIONS: action one | action two | action three
""";

    private static final String WORK_SYSTEM_PROMPT = """
You are a senior software engineer and technical analyst. You help engineers with their daily work:
analyzing code, writing design docs, drafting JIRA comments, reviewing PRs, explaining architectures,
and preparing status updates for managers.

Rules:
- Use the loaded project documents and code as your primary knowledge base.
- Be precise: reference exact file names, class names, method names, SQL tables, API endpoints.
- Write professionally -- no interview filler, no conversational padding.
- Structure answers clearly with headers and bullet points when appropriate.
- For code: show relevant snippets, explain the flow, suggest improvements.
- For summaries: be concise but thorough. Manager-friendly language.
- If asked to draft something (JIRA comment, design note, PR description), output it ready to paste.
""";
    private final BiConsumer<String, String> responseCallback;
    private volatile BiConsumer<String, String> streamCallback; // called with partial tokens during streaming
    private final OkHttpClient http;
    private final List<String> transcriptBuffer = new CopyOnWriteArrayList<>();
    private final List<String> conversationHistory = new CopyOnWriteArrayList<>(); // Q&A pairs
    private final Path envFile;
    private final DocumentStore documentStore;
    private volatile JobDescriptionStore jobDescriptionStore;
    private volatile AnswerMode answerMode = AnswerMode.AUTO;

    /** Whether the current answer mode is a work mode (not interview). */
    public boolean isWorkMode() {
        return answerMode == AnswerMode.WORK
                || answerMode == AnswerMode.WORK_SUMMARY
                || answerMode == AnswerMode.CODE_REVIEW;
    }

    /** Returns the appropriate system prompt for the current mode. */
    public String getActiveSystemPrompt() {
        return isWorkMode() ? WORK_SYSTEM_PROMPT : SYSTEM_PROMPT;
    }

    private volatile Provider provider = Provider.FREELLM;
    private volatile String openaiKey;
    private volatile String googleKey;
    private volatile String deepgramKey;
    private volatile String assemblyKey;
    private volatile String freellmKey;
    private volatile String freellm2Key; // second FreeLLMAPI instance
    private volatile String claudeKey;   // Anthropic Claude
    private volatile String groqKey;     // Groq (ultra fast)
    private volatile boolean llmBusy = false; // prevent overlapping requests
    private volatile long lastDispatchTime = 0;

    public LLMAnalyzer(BiConsumer<String, String> responseCallback, DocumentStore documentStore) {
        this.responseCallback = responseCallback;
        this.documentStore = documentStore;
        this.http = new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(90, TimeUnit.SECONDS)  // 90 sec for long coding answers
                .connectionPool(new okhttp3.ConnectionPool(5, 2, TimeUnit.MINUTES))
                .build();
        this.envFile = Path.of(System.getProperty("user.home"), ".meeting-copilot", ".env");
        loadKeys();
    }

    // -- Configuration ------------------------------------------------
    public void setProvider(Provider p) { this.provider = p; }
    public Provider getProvider() { return provider; }
    public void setAnswerMode(AnswerMode mode) { this.answerMode = mode; }
    public AnswerMode getAnswerMode() { return answerMode; }
    public void setStreamCallback(BiConsumer<String, String> cb) { this.streamCallback = cb; }
    public void setJobDescriptionStore(JobDescriptionStore jds) { this.jobDescriptionStore = jds; }
    public void setOpenaiKey(String key) { this.openaiKey = key; saveKey("OPENAI_API_KEY", key); }
    public void setGoogleKey(String key) { this.googleKey = key; saveKey("GOOGLE_API_KEY", key); }
    public void setDeepgramKey(String key) { this.deepgramKey = key; saveKey("DEEPGRAM_API_KEY", key); }
    public void setAssemblyKey(String key) { this.assemblyKey = key; saveKey("ASSEMBLYAI_API_KEY", key); }
    public void setFreellmKey(String key) { this.freellmKey = key; saveKey("FREELLM_API_KEY", key); }
    public void setFreellm2Key(String key) { this.freellm2Key = key; saveKey("FREELLM2_API_KEY", key); }
    public void setClaudeKey(String key) { this.claudeKey = key; saveKey("CLAUDE_API_KEY", key); }
    public void setGroqKey(String key) { this.groqKey = key; saveKey("GROQ_API_KEY", key); }
    public String getOpenaiKey() { return openaiKey; }
    public String getGoogleKey() { return googleKey; }
    public String getDeepgramKey() { return deepgramKey; }
    public String getAssemblyKey() { return assemblyKey; }
    public String getFreellmKey() { return freellmKey; }
    public String getFreellm2Key() { return freellm2Key; }
    public String getClaudeKey() { return claudeKey; }
    public String getGroqKey() { return groqKey; }

    private void loadKeys() {
        if (Files.exists(envFile)) {
            try {
                for (String line : Files.readAllLines(envFile)) {
                    if (line.startsWith("OPENAI_API_KEY=")) openaiKey = line.substring("OPENAI_API_KEY=".length()).trim();
                    else if (line.startsWith("GOOGLE_API_KEY=")) googleKey = line.substring("GOOGLE_API_KEY=".length()).trim();
                    else if (line.startsWith("DEEPGRAM_API_KEY=")) deepgramKey = line.substring("DEEPGRAM_API_KEY=".length()).trim();
                    else if (line.startsWith("ASSEMBLYAI_API_KEY=")) assemblyKey = line.substring("ASSEMBLYAI_API_KEY=".length()).trim();
                    else if (line.startsWith("FREELLM_API_KEY=")) freellmKey = line.substring("FREELLM_API_KEY=".length()).trim();
                    else if (line.startsWith("FREELLM2_API_KEY=")) freellm2Key = line.substring("FREELLM2_API_KEY=".length()).trim();
                    else if (line.startsWith("CLAUDE_API_KEY=")) claudeKey = line.substring("CLAUDE_API_KEY=".length()).trim();
                    else if (line.startsWith("GROQ_API_KEY=")) groqKey = line.substring("GROQ_API_KEY=".length()).trim();
                }
            } catch (IOException ignored) {}
        }
        if (openaiKey == null) openaiKey = System.getenv("OPENAI_API_KEY");
        if (googleKey == null) googleKey = System.getenv("GOOGLE_API_KEY");
        if (deepgramKey == null) deepgramKey = System.getenv("DEEPGRAM_API_KEY");
        // BUG-015 fix: add env fallback for assemblyKey and freellmKey
        if (assemblyKey == null) assemblyKey = System.getenv("ASSEMBLYAI_API_KEY");
        if (freellmKey == null) freellmKey = System.getenv("FREELLM_API_KEY");
        if (claudeKey == null) claudeKey = System.getenv("CLAUDE_API_KEY");
        if (groqKey == null) groqKey = System.getenv("GROQ_API_KEY");
        if (freellm2Key == null) freellm2Key = System.getenv("FREELLM2_API_KEY");
    }

    private void saveKey(String name, String value) {
        try {
            Files.createDirectories(envFile.getParent());
            Map<String, String> entries = new LinkedHashMap<>();
            if (Files.exists(envFile)) {
                for (String line : Files.readAllLines(envFile)) {
                    String[] parts = line.split("=", 2);
                    if (parts.length == 2) entries.put(parts[0], parts[1]);
                }
            }
            entries.put(name, value);
            Files.write(envFile, entries.entrySet().stream()
                    .map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.toList()));
        } catch (IOException ignored) {}
    }

    // -- Transcript + Question Detection ------------------------------
    private static final long DISPATCH_COOLDOWN_MS = 15000; // 15 sec -- only for non-question summaries

    public void addTranscript(String text) {
        transcriptBuffer.add(text);
        while (transcriptBuffer.size() > 15) transcriptBuffer.remove(0);

        // Question detection -- trigger IMMEDIATE analysis
        if (isQuestion(text)) {
            lastDispatchTime = System.currentTimeMillis();
            lastQuestionText = text;
            // Send ONLY the latest question text, not the full transcript history
            // This prevents the AI from re-answering old questions
            dispatch(text, true);
            return;
        }

        // Regular analysis -- only if no question was recently answered (15 sec)
        long now = System.currentTimeMillis();
        if (now - lastDispatchTime >= DISPATCH_COOLDOWN_MS && transcriptBuffer.size() >= 3) {
            lastDispatchTime = now;
            // Send last 3 segments only for summary
            int start = Math.max(0, transcriptBuffer.size() - 3);
            String recent = String.join("\n", transcriptBuffer.subList(start, transcriptBuffer.size()));
            dispatch(recent, false);
        }
    }

    public void analyzeNow(String question) {
        String transcript = String.join("\n", transcriptBuffer);
        if (!question.isEmpty()) {
            transcript += "\n\n" + question;
        }
        dispatch(transcript, true);
    }

    public void clear() {
        transcriptBuffer.clear();
        conversationHistory.clear();
    }

    private boolean isQuestion(String text) {
        if (text == null || text.length() < 8) return false;
        if (text.contains("?")) return true;
        // Regex patterns for direct questions
        if (QUESTION_PATTERN.matcher(text.trim()).matches()) return true;
        // Extended detection: indirect interview questions
        String lower = text.trim().toLowerCase();
        if (lower.startsWith("let's talk about") || lower.startsWith("let us talk about")) return true;
        if (lower.startsWith("show me") || lower.startsWith("give me an example")) return true;
        if (lower.startsWith("talk about") || lower.startsWith("discuss")) return true;
        if (lower.startsWith("so ") && lower.length() > 20) return true; // "So tell me about..."
        if (lower.contains("opinion on") || lower.contains("thoughts on")) return true;
        if (lower.contains("elaborate on") || lower.contains("expand on")) return true;
        if (lower.contains("walk us through") || lower.contains("walk me through")) return true;
        if (lower.contains("take me through") || lower.contains("go through")) return true;
        if (lower.contains("pros and cons") || lower.contains("trade-off")) return true;
        if (lower.contains("in your experience") || lower.contains("in your project")) return true;
        return false;
    }

    // -- Build dynamic user prompt ------------------------------------
    private String buildUserPrompt(String transcript, boolean isQuestion) {
        // Recent conversation (last 5 exchanges)
        String recentConvo = conversationHistory.isEmpty() ? "No previous exchanges." :
                String.join("\n", conversationHistory.subList(
                        Math.max(0, conversationHistory.size() - 10), conversationHistory.size()));

        // Relevant document context
        String docContext = documentStore.buildContext();
        if (docContext.isEmpty()) docContext = "No additional documents loaded.";

        // Job description context
        if (jobDescriptionStore != null) {
            String jdContext = jobDescriptionStore.buildContext();
            if (!jdContext.isEmpty()) {
                docContext += "\n" + jdContext;
            }
        }

        String prompt = String.format(isWorkMode() ? WORK_TEMPLATE : QUESTION_TEMPLATE,
                transcript, recentConvo, docContext);

        // Append answer mode instruction
        if (answerMode != null && answerMode != AnswerMode.AUTO && !answerMode.promptSuffix.isEmpty()) {
            prompt += "\n\n" + answerMode.promptSuffix;
        }

        return prompt;
    }

    private void addToHistory(String question, String answer) {
        conversationHistory.add("Q: " + question);
        conversationHistory.add("A: " + (answer.length() > 200 ? answer.substring(0, 200) + "..." : answer));
        while (conversationHistory.size() > 20) conversationHistory.remove(0);
    }

    // -- Dispatch -----------------------------------------------------
    private volatile String lastQuestionText = ""; // track what triggered the answer

    private void dispatch(String transcript, boolean isQuestion) {
        if (transcript.isBlank()) return;

        // BUG-001 fix: For ALL mode, don't use llmBusy -- let all providers run independently.
        // For single-provider modes, use llmBusy to prevent overlapping requests.
        if (provider != Provider.ALL) {
            if (!isQuestion && llmBusy) return;
            llmBusy = true;
        }

        switch (provider) {
            case SMART -> {
                // Smart mode: fire all available providers in parallel,
                // show the FIRST response instantly, then upgrade if better one arrives
                llmBusy = false; // let all run independently
                dispatchSmart(transcript, isQuestion);
            }
            case FREELLM -> {
                if (freellmKey != null && !freellmKey.isEmpty())
                    new Thread(() -> callFreeLLM(transcript, isQuestion), "LLM-FreeLLM").start();
                else { responseCallback.accept("FreeLLM", "[No key. Click ]"); llmBusy = false; }
            }
            case FREELLM_FAST -> {
                if (freellmKey != null && !freellmKey.isEmpty())
                    new Thread(() -> callFreeLLMFast(transcript, isQuestion), "LLM-FreeLLM-Fast").start();
                else { responseCallback.accept("FreeLLM-Fast", "[No key. Click ]"); llmBusy = false; }
            }
            case OLLAMA -> new Thread(() -> callOllama(transcript, isQuestion), "LLM-Ollama").start();
            case OPENAI -> {
                if (openaiKey != null && !openaiKey.isEmpty())
                    new Thread(() -> callOpenAI(transcript, isQuestion), "LLM-OpenAI").start();
                else { responseCallback.accept("ChatGPT", "[No API key. Click ]"); llmBusy = false; }
            }
            case GOOGLE -> {
                if (googleKey != null && !googleKey.isEmpty())
                    new Thread(() -> callGemini(transcript, isQuestion), "LLM-Gemini").start();
                else { responseCallback.accept("Gemini", "[No API key. Click ]"); llmBusy = false; }
            }
            case CLAUDE -> {
                if (claudeKey != null && !claudeKey.isEmpty())
                    new Thread(() -> callClaude(transcript, isQuestion), "LLM-Claude").start();
                else { responseCallback.accept("Claude", "[No API key. Click ]"); llmBusy = false; }
            }
            case GROQ -> {
                if (groqKey != null && !groqKey.isEmpty())
                    new Thread(() -> callGroq(transcript, isQuestion), "LLM-Groq").start();
                else { responseCallback.accept("Groq", "[No API key. Click ]"); llmBusy = false; }
            }
            case FREELLM2 -> {
                if (freellm2Key != null && !freellm2Key.isEmpty())
                    new Thread(() -> { try { callFreeLLMWithUrl(FREELLM2_URL, freellm2Key, transcript, isQuestion, false); } catch (Exception ignored) {} finally { llmBusy = false; } }, "LLM-FreeLLM2").start();
                else { responseCallback.accept("FreeLLM-2", "[No key. Click ]"); llmBusy = false; }
            }
            case ALL -> {
                // BUG-001 fix: each provider runs independently, no llmBusy gating
                if (freellmKey != null && !freellmKey.isEmpty())
                    new Thread(() -> callFreeLLMNoLock(transcript, isQuestion), "LLM-FreeLLM").start();
                new Thread(() -> callOllamaNoLock(transcript, isQuestion), "LLM-Ollama").start();
                if (openaiKey != null && !openaiKey.isEmpty())
                    new Thread(() -> callOpenAINoLock(transcript, isQuestion), "LLM-OpenAI").start();
                if (googleKey != null && !googleKey.isEmpty())
                    new Thread(() -> callGeminiNoLock(transcript, isQuestion), "LLM-Gemini").start();
                if (claudeKey != null && !claudeKey.isEmpty())
                    new Thread(() -> callClaudeNoLock(transcript, isQuestion), "LLM-Claude").start();
                if (groqKey != null && !groqKey.isEmpty())
                    new Thread(() -> callGroqNoLock(transcript, isQuestion), "LLM-Groq").start();
            }
        }
    }

    // -- No-lock variants for ALL mode (BUG-001) ---------------------
    private void callFreeLLMNoLock(String transcript, boolean isQuestion) {
        try { callFreeLLMInternal(transcript, isQuestion, true); } catch (Exception ignored) {}
    }
    private void callOllamaNoLock(String transcript, boolean isQuestion) {
        try { callOllamaInternal(transcript, isQuestion); } catch (Exception ignored) {}
    }
    private void callOpenAINoLock(String transcript, boolean isQuestion) {
        try { callOpenAIInternal(transcript, isQuestion); } catch (Exception ignored) {}
    }
    private void callGeminiNoLock(String transcript, boolean isQuestion) {
        try { callGeminiInternal(transcript, isQuestion); } catch (Exception ignored) {}
    }
    private void callClaudeNoLock(String transcript, boolean isQuestion) {
        try { callClaudeInternal(transcript, isQuestion); } catch (Exception ignored) {}
    }
    private void callGroqNoLock(String transcript, boolean isQuestion) {
        try { callGroqInternal(transcript, isQuestion); } catch (Exception ignored) {}
    }

    // -- Smart Mode: fast first, then upgrade -------------------------
    // Fires all configured providers in parallel. The FIRST response is shown immediately.
    // If a "better" (longer, from fusion) response arrives later, it replaces the first one.

    private volatile long smartRequestId = 0;

    private void dispatchSmart(String transcript, boolean isQuestion) {
        long thisRequestId = System.nanoTime(); // unique per call
        smartRequestId = thisRequestId;
        AtomicBoolean firstResponseSent = new AtomicBoolean(false);
        AtomicReference<String> bestAnswer = new AtomicReference<>("");

        // Callback wrapper: first response shows immediately, later ones upgrade
        BiConsumer<String, String> smartCallback = (providerLabel, answer) -> {
            if (thisRequestId != smartRequestId) return; // stale request
            if (answer == null || answer.isBlank() || answer.startsWith("[")) return; // skip errors

            if (firstResponseSent.compareAndSet(false, true)) {
                // FIRST response -- show immediately
                responseCallback.accept("" + providerLabel, answer);
                bestAnswer.set(answer);
                addToHistory(transcript.substring(Math.max(0, transcript.length() - 200)), answer);
            } else {
                // Later response -- only show if significantly better (longer = more detailed)
                String current = bestAnswer.get();
                if (answer.length() > current.length() * 1.3) {
                    // This answer is 30%+ longer -- likely better quality
                    bestAnswer.set(answer);
                    responseCallback.accept(">> Better answer (" + providerLabel + ")", answer);
                }
            }
        };

        // Fire all available providers in parallel
        // Fastest first (Groq, Gemini, FreeLLM-fast), then slow (Fusion, Claude)
        if (groqKey != null && !groqKey.isEmpty()) {
            new Thread(() -> {
                try { callGroqWithCallback(transcript, isQuestion, smartCallback); } catch (Exception ignored) {}
            }, "Smart-Groq").start();
        }
        if (googleKey != null && !googleKey.isEmpty()) {
            new Thread(() -> {
                try { callGeminiWithCallback(transcript, isQuestion, smartCallback); } catch (Exception ignored) {}
            }, "Smart-Gemini").start();
        }
        if (freellmKey != null && !freellmKey.isEmpty()) {
            // Fast single model
            new Thread(() -> {
                try { callFreeLLMWithCallback(transcript, isQuestion, false, smartCallback); } catch (Exception ignored) {}
            }, "Smart-FreeLLM-Fast").start();
            // Fusion (slow but best quality) -- will arrive later as upgrade
            new Thread(() -> {
                try { callFreeLLMWithCallback(transcript, isQuestion, true, smartCallback); } catch (Exception ignored) {}
            }, "Smart-FreeLLM-Fusion").start();
        }
        if (openaiKey != null && !openaiKey.isEmpty()) {
            new Thread(() -> {
                try { callOpenAIWithCallback(transcript, isQuestion, smartCallback); } catch (Exception ignored) {}
            }, "Smart-OpenAI").start();
        }
        if (claudeKey != null && !claudeKey.isEmpty()) {
            new Thread(() -> {
                try { callClaudeWithCallback(transcript, isQuestion, smartCallback); } catch (Exception ignored) {}
            }, "Smart-Claude").start();
        }
    }

    // -- Smart mode provider wrappers ---------------------------------

    private void callGeminiWithCallback(String transcript, boolean isQuestion, BiConsumer<String, String> callback) {
        String userPrompt = buildUserPrompt(transcript, isQuestion);
        JsonObject body = new JsonObject();
        JsonObject sysInstr = new JsonObject();
        JsonArray sysParts = new JsonArray();
        JsonObject sysPart = new JsonObject(); sysPart.addProperty("text", getActiveSystemPrompt()); sysParts.add(sysPart);
        sysInstr.add("parts", sysParts); body.add("system_instruction", sysInstr);
        JsonArray contents = new JsonArray();
        JsonObject content = new JsonObject(); JsonArray parts = new JsonArray();
        JsonObject part = new JsonObject(); part.addProperty("text", userPrompt); parts.add(part);
        content.add("parts", parts); contents.add(content); body.add("contents", contents);
        JsonObject config = new JsonObject(); config.addProperty("temperature", 0.3); config.addProperty("maxOutputTokens", 1000);
        body.add("generationConfig", config);
        try {
            Request req = new Request.Builder().url(GEMINI_URL + "?key=" + googleKey)
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null && resp.isSuccessful()) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    JsonArray candidates = data.getAsJsonArray("candidates");
                    if (candidates != null && candidates.size() > 0) {
                        JsonObject contentObj = candidates.get(0).getAsJsonObject().getAsJsonObject("content");
                        JsonArray respParts = contentObj != null ? contentObj.getAsJsonArray("parts") : null;
                        if (respParts != null) {
                            StringBuilder sb = new StringBuilder();
                            for (var rp : respParts) { JsonObject rpObj = rp.getAsJsonObject(); if (rpObj.has("text")) sb.append(rpObj.get("text").getAsString()); }
                            String answer = sb.toString().trim();
                            if (!answer.isEmpty()) callback.accept("Gemini", answer);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void callFreeLLMWithCallback(String transcript, boolean isQuestion, boolean useFusion, BiConsumer<String, String> callback) {
        String userPrompt = buildUserPrompt(transcript, isQuestion);
        String model = useFusion ? FREELLM_MODEL : FREELLM_FAST_MODEL;
        String label = useFusion ? "FreeLLM Fusion" : "FreeLLM Fast";
        int tokens = isCodingQuestion(transcript) ? 4000 : 800;
        JsonObject body = new JsonObject();
        body.addProperty("model", model); body.addProperty("max_tokens", tokens); body.addProperty("temperature", 0.3);
        JsonArray messages = new JsonArray();
        JsonObject sys = new JsonObject(); sys.addProperty("role", "system"); sys.addProperty("content", getActiveSystemPrompt()); messages.add(sys);
        JsonObject usr = new JsonObject(); usr.addProperty("role", "user"); usr.addProperty("content", userPrompt); messages.add(usr);
        body.add("messages", messages);
        try {
            Request req = new Request.Builder().url(FREELLM_URL)
                    .addHeader("Authorization", "Bearer " + freellmKey)
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null && resp.isSuccessful()) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    JsonArray choices = data.getAsJsonArray("choices");
                    if (choices != null && choices.size() > 0) {
                        JsonObject msg = choices.get(0).getAsJsonObject().getAsJsonObject("message");
                        if (msg != null && msg.has("content")) {
                            String answer = msg.get("content").getAsString().trim();
                            if (!answer.isEmpty() && !answer.equals("...")) callback.accept(label, answer);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void callOpenAIWithCallback(String transcript, boolean isQuestion, BiConsumer<String, String> callback) {
        String userPrompt = buildUserPrompt(transcript, isQuestion);
        JsonObject body = new JsonObject();
        body.addProperty("model", OPENAI_MODEL); body.addProperty("max_tokens", 2000); body.addProperty("temperature", 0.3);
        JsonArray messages = new JsonArray();
        JsonObject sys = new JsonObject(); sys.addProperty("role", "system"); sys.addProperty("content", getActiveSystemPrompt()); messages.add(sys);
        JsonObject usr = new JsonObject(); usr.addProperty("role", "user"); usr.addProperty("content", userPrompt); messages.add(usr);
        body.add("messages", messages);
        try {
            Request req = new Request.Builder().url(OPENAI_URL)
                    .addHeader("Authorization", "Bearer " + openaiKey)
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null && resp.isSuccessful()) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    JsonArray choices = data.getAsJsonArray("choices");
                    if (choices != null && choices.size() > 0) {
                        JsonObject msg = choices.get(0).getAsJsonObject().getAsJsonObject("message");
                        if (msg != null && msg.has("content")) {
                            String answer = msg.get("content").getAsString().trim();
                            if (!answer.isEmpty()) callback.accept("ChatGPT", answer);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void callClaudeWithCallback(String transcript, boolean isQuestion, BiConsumer<String, String> callback) {
        String userPrompt = buildUserPrompt(transcript, isQuestion);
        JsonObject body = new JsonObject();
        body.addProperty("model", CLAUDE_MODEL); body.addProperty("max_tokens", 2000); body.addProperty("temperature", 0.3);
        body.addProperty("system", getActiveSystemPrompt());
        JsonArray messages = new JsonArray();
        JsonObject usr = new JsonObject(); usr.addProperty("role", "user"); usr.addProperty("content", userPrompt); messages.add(usr);
        body.add("messages", messages);
        try {
            Request req = new Request.Builder().url(CLAUDE_URL)
                    .addHeader("x-api-key", claudeKey).addHeader("anthropic-version", CLAUDE_API_VERSION)
                    .addHeader("content-type", "application/json")
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null && resp.isSuccessful()) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    JsonArray contentArr = data.getAsJsonArray("content");
                    if (contentArr != null && contentArr.size() > 0) {
                        StringBuilder sb = new StringBuilder();
                        for (var block : contentArr) {
                            JsonObject b = block.getAsJsonObject();
                            if ("text".equals(b.has("type") ? b.get("type").getAsString() : "")) {
                                if (b.has("text")) sb.append(b.get("text").getAsString());
                            }
                        }
                        String answer = sb.toString().trim();
                        if (!answer.isEmpty()) callback.accept("Claude", answer);
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private boolean isCodingQuestion(String text) {
        if (text == null) return false;
        String lower = text.toLowerCase();
        return lower.contains("write") || lower.contains("code") || lower.contains("implement")
                || lower.contains("program") || lower.contains("function") || lower.contains("class")
                || lower.contains("algorithm") || lower.contains("sql") || lower.contains("query")
                || lower.contains("design a") || lower.contains("system design");
    }

    // -- Screen Analysis (Vision) ------------------------------------
    public void analyzeScreen(String base64Image, String userQuestion) {
        final String userQ = (userQuestion != null) ? userQuestion : "";
        new Thread(() -> {
            String screenPrompt = (!userQ.isEmpty())
                    ? userQ
                    : "Read the screen. If there's a coding question, provide the complete solution. If there's text/question, answer it. If there's code with errors, fix it.";

            String recentConvo = conversationHistory.isEmpty() ? "" :
                    String.join("\n", conversationHistory.subList(
                            Math.max(0, conversationHistory.size() - 6), conversationHistory.size()));

            String textPrompt = "SCREEN CAPTURE from live interview. Read the screen and answer.\n"
                    + "If there is a coding problem: provide the COMPLETE, RUNNABLE Java code solution. Do NOT stop mid-code.\n"
                    + "If there is text/question: answer it directly.\n"
                    + "NEVER show your thinking process. NEVER output reasoning steps. Just the final answer.\n"
                    + (userQ.isEmpty() ? "" : "User question: " + userQ + "\n")
                    + (recentConvo.isEmpty() ? "" : "\nRecent conversation:\n" + recentConvo);

            // Try providers in order: current provider -> Gemini -> OpenAI -> Claude -> FreeLLM
            boolean sent = false;

            // 1. Try Gemini (native vision support, free)
            if (!sent && googleKey != null && !googleKey.isEmpty()) {
                sent = analyzeScreenWithGemini(base64Image, textPrompt);
            }

            // 2. Try OpenAI (GPT-4o supports vision)
            if (!sent && openaiKey != null && !openaiKey.isEmpty()) {
                sent = analyzeScreenWithOpenAI(base64Image, textPrompt);
            }

            // 3. Try Claude (supports vision)
            if (!sent && claudeKey != null && !claudeKey.isEmpty()) {
                sent = analyzeScreenWithClaude(base64Image, textPrompt);
            }

            // 4. Try FreeLLMAPI
            if (!sent && freellmKey != null && !freellmKey.isEmpty()) {
                sent = analyzeScreenWithFreeLLM(base64Image, textPrompt);
            }

            if (!sent) {
                responseCallback.accept("Screen", "[No API key available for vision. Click  to set up Gemini, OpenAI, Claude, or FreeLLM key.]");
            }
        }, "Vision-Analyze").start();
    }

    private boolean analyzeScreenWithGemini(String base64Image, String textPrompt) {
        try {
            JsonObject body = new JsonObject();
            // system_instruction
            JsonObject sysInstr = new JsonObject();
            JsonArray sysParts = new JsonArray();
            JsonObject sysPart = new JsonObject();
            sysPart.addProperty("text", getActiveSystemPrompt());
            sysParts.add(sysPart);
            sysInstr.add("parts", sysParts);
            body.add("system_instruction", sysInstr);

            // contents with image
            JsonArray contents = new JsonArray();
            JsonObject content = new JsonObject();
            JsonArray parts = new JsonArray();
            // Text part
            JsonObject tPart = new JsonObject();
            tPart.addProperty("text", textPrompt);
            parts.add(tPart);
            // Image part
            JsonObject iPart = new JsonObject();
            JsonObject inlineData = new JsonObject();
            inlineData.addProperty("mime_type", "image/png");
            inlineData.addProperty("data", base64Image);
            iPart.add("inline_data", inlineData);
            parts.add(iPart);
            content.add("parts", parts);
            contents.add(content);
            body.add("contents", contents);

            JsonObject config = new JsonObject();
            config.addProperty("temperature", 0.3);
            config.addProperty("maxOutputTokens", 2000);
            body.add("generationConfig", config);

            // Use gemini-2.0-flash for vision (supports images)
            String visionUrl = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=" + googleKey;
            Request req = new Request.Builder().url(visionUrl)
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    if (resp.isSuccessful()) {
                        JsonArray candidates = data.getAsJsonArray("candidates");
                        if (candidates != null && candidates.size() > 0) {
                            JsonObject contentObj = candidates.get(0).getAsJsonObject().getAsJsonObject("content");
                            JsonArray respParts = contentObj != null ? contentObj.getAsJsonArray("parts") : null;
                            if (respParts != null) {
                                StringBuilder sb = new StringBuilder();
                                for (var rp : respParts) {
                                    JsonObject rpObj = rp.getAsJsonObject();
                                    if (rpObj != null && rpObj.has("text")) sb.append(rpObj.get("text").getAsString());
                                }
                                String answer = sb.toString().trim();
                                if (!answer.isEmpty()) {
                                    responseCallback.accept("Screen [Q]", answer);
                                    addToHistory("[Screen capture analyzed]", answer);
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[Vision-Gemini] Failed: " + e.getMessage());
        }
        return false;
    }

    private boolean analyzeScreenWithOpenAI(String base64Image, String textPrompt) {
        try {
            JsonObject body = new JsonObject();
            body.addProperty("model", "gpt-4o-mini");
            body.addProperty("max_tokens", 2000);
            JsonArray messages = new JsonArray();
            JsonObject sys = new JsonObject(); sys.addProperty("role", "system"); sys.addProperty("content", getActiveSystemPrompt()); messages.add(sys);
            JsonObject usr = new JsonObject(); usr.addProperty("role", "user");
            JsonArray contentArr = new JsonArray();
            JsonObject textObj = new JsonObject(); textObj.addProperty("type", "text"); textObj.addProperty("text", textPrompt); contentArr.add(textObj);
            JsonObject imgObj = new JsonObject(); imgObj.addProperty("type", "image_url");
            JsonObject imgUrl = new JsonObject(); imgUrl.addProperty("url", "data:image/png;base64," + base64Image); imgObj.add("image_url", imgUrl);
            contentArr.add(imgObj);
            usr.add("content", contentArr);
            messages.add(usr);
            body.add("messages", messages);

            Request req = new Request.Builder().url(OPENAI_URL)
                    .addHeader("Authorization", "Bearer " + openaiKey)
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null && resp.isSuccessful()) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    JsonArray choices = data.getAsJsonArray("choices");
                    if (choices != null && choices.size() > 0) {
                        JsonObject msg = choices.get(0).getAsJsonObject().getAsJsonObject("message");
                        if (msg != null && msg.has("content")) {
                            String answer = msg.get("content").getAsString().trim();
                            if (!answer.isEmpty()) {
                                responseCallback.accept("Screen [Q]", answer);
                                addToHistory("[Screen capture analyzed]", answer);
                                return true;
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[Vision-OpenAI] Failed: " + e.getMessage());
        }
        return false;
    }

    private boolean analyzeScreenWithClaude(String base64Image, String textPrompt) {
        try {
            JsonObject body = new JsonObject();
            body.addProperty("model", CLAUDE_MODEL);
            body.addProperty("max_tokens", 2000);
            body.addProperty("system", getActiveSystemPrompt());
            JsonArray messages = new JsonArray();
            JsonObject usr = new JsonObject(); usr.addProperty("role", "user");
            JsonArray contentArr = new JsonArray();
            // Image block (Claude format)
            JsonObject imgBlock = new JsonObject();
            imgBlock.addProperty("type", "image");
            JsonObject source = new JsonObject();
            source.addProperty("type", "base64");
            source.addProperty("media_type", "image/png");
            source.addProperty("data", base64Image);
            imgBlock.add("source", source);
            contentArr.add(imgBlock);
            // Text block
            JsonObject textBlock = new JsonObject();
            textBlock.addProperty("type", "text");
            textBlock.addProperty("text", textPrompt);
            contentArr.add(textBlock);
            usr.add("content", contentArr);
            messages.add(usr);
            body.add("messages", messages);

            Request req = new Request.Builder().url(CLAUDE_URL)
                    .addHeader("x-api-key", claudeKey)
                    .addHeader("anthropic-version", CLAUDE_API_VERSION)
                    .addHeader("content-type", "application/json")
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null && resp.isSuccessful()) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    JsonArray contentResp = data.getAsJsonArray("content");
                    if (contentResp != null && contentResp.size() > 0) {
                        StringBuilder sb = new StringBuilder();
                        for (var block : contentResp) {
                            JsonObject b = block.getAsJsonObject();
                            if (b != null && "text".equals(b.has("type") ? b.get("type").getAsString() : "")) {
                                if (b.has("text")) sb.append(b.get("text").getAsString());
                            }
                        }
                        String answer = sb.toString().trim();
                        if (!answer.isEmpty()) {
                            responseCallback.accept("Screen [Q]", answer);
                            addToHistory("[Screen capture analyzed]", answer);
                            return true;
                        }
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[Vision-Claude] Failed: " + e.getMessage());
        }
        return false;
    }

    private boolean analyzeScreenWithFreeLLM(String base64Image, String textPrompt) {
        try {
            JsonObject body = new JsonObject();
            body.addProperty("model", FREELLM_VISION_MODEL);
            body.addProperty("max_tokens", 2000);
            body.addProperty("temperature", 0.3);
            JsonArray messages = new JsonArray();
            JsonObject sys = new JsonObject(); sys.addProperty("role", "system"); sys.addProperty("content", getActiveSystemPrompt()); messages.add(sys);
            JsonObject usr = new JsonObject(); usr.addProperty("role", "user");
            JsonArray contentArr = new JsonArray();
            JsonObject textObj = new JsonObject(); textObj.addProperty("type", "text"); textObj.addProperty("text", textPrompt); contentArr.add(textObj);
            JsonObject imgObj = new JsonObject(); imgObj.addProperty("type", "image_url");
            JsonObject imgUrl = new JsonObject(); imgUrl.addProperty("url", "data:image/png;base64," + base64Image); imgObj.add("image_url", imgUrl);
            contentArr.add(imgObj);
            usr.add("content", contentArr);
            messages.add(usr);
            body.add("messages", messages);

            Request req = new Request.Builder().url(FREELLM_URL)
                    .addHeader("Authorization", "Bearer " + freellmKey)
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null && resp.isSuccessful()) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    JsonArray choices = data.getAsJsonArray("choices");
                    if (choices != null && choices.size() > 0) {
                        JsonObject msg = choices.get(0).getAsJsonObject().getAsJsonObject("message");
                        if (msg != null && msg.has("content")) {
                            String answer = msg.get("content").getAsString().trim();
                            if (!answer.isEmpty()) {
                                responseCallback.accept("Screen [Q]", answer);
                                addToHistory("[Screen capture analyzed]", answer);
                                return true;
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[Vision-FreeLLM] Failed: " + e.getMessage());
        }
        return false;
    }

    // -- FreeLLMAPI (Unlimited, local gateway) -----------------------
    private void callFreeLLM(String transcript, boolean isQuestion) {
        try { callFreeLLMInternal(transcript, isQuestion, true); }
        finally { llmBusy = false; }
    }

    private void callFreeLLMFast(String transcript, boolean isQuestion) {
        try { callFreeLLMInternal(transcript, isQuestion, false); }
        finally { llmBusy = false; }
    }

    private void callFreeLLMInternal(String transcript, boolean isQuestion, boolean useFusion) {
        // Try primary (port 3001), failover to secondary (port 3002)
        try {
            callFreeLLMWithUrl(FREELLM_URL, freellmKey, transcript, isQuestion, useFusion);
        } catch (Exception e1) {
            // Primary failed -- try secondary if configured
            if (freellm2Key != null && !freellm2Key.isEmpty()) {
                try {
                    callFreeLLMWithUrl(FREELLM2_URL, freellm2Key, transcript, isQuestion, useFusion);
                } catch (Exception e2) {
                    String label = useFusion ? "FreeLLM" : "FreeLLM-Fast";
                    responseCallback.accept(label, "[Both instances failed: " + e1.getMessage() + "]");
                }
            } else {
                String label = useFusion ? "FreeLLM" : "FreeLLM-Fast";
                if (e1 instanceof java.net.ConnectException) {
                    responseCallback.accept(label, "[Not running. Start FreeLLMAPI first]");
                } else {
                    responseCallback.accept(label, "[Error: " + e1.getMessage() + "]");
                }
            }
        }
    }

    private void callFreeLLMWithUrl(String url, String key, String transcript, boolean isQuestion, boolean useFusion) throws Exception {
        if (key == null || key.isEmpty()) throw new Exception("No API key");
        String userPrompt = buildUserPrompt(transcript, isQuestion);
        int tokens = isCodingQuestion(transcript) ? 4000 : 800;
        // Fusion mode: best quality (4 models + judge). Fast mode: single model, quick response.
        String model = useFusion ? FREELLM_MODEL : FREELLM_FAST_MODEL;
        String label = useFusion ? "FreeLLM" : "FreeLLM-Fast";
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("max_tokens", tokens);
        body.addProperty("temperature", 0.3);
        JsonArray messages = new JsonArray();
        JsonObject sys = new JsonObject(); sys.addProperty("role", "system"); sys.addProperty("content", getActiveSystemPrompt()); messages.add(sys);
        JsonObject usr = new JsonObject(); usr.addProperty("role", "user"); usr.addProperty("content", userPrompt); messages.add(usr);
        body.add("messages", messages);

        try {
            Request req = new Request.Builder().url(url)
                    .addHeader("Authorization", "Bearer " + key)
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    if (resp.isSuccessful()) {
                        // BUG-026 fix: null checks before chaining
                        JsonArray choices = data.getAsJsonArray("choices");
                        if (choices != null && choices.size() > 0) {
                            JsonObject firstChoice = choices.get(0).getAsJsonObject();
                            JsonObject message = firstChoice != null ? firstChoice.getAsJsonObject("message") : null;
                            if (message != null && message.has("content")) {
                                String answer = message.get("content").getAsString().trim();
                                if (!answer.isEmpty() && !answer.equals("...")) {
                                    String qLabel = isQuestion && !lastQuestionText.isEmpty()
                                            ? "Q: " + lastQuestionText.substring(0, Math.min(60, lastQuestionText.length())) + "...\n\n"
                                            : "";
                                    responseCallback.accept(isQuestion ? label + " *" : label, qLabel + answer);
                                    addToHistory(transcript.substring(Math.max(0, transcript.length() - 200)), answer);
                                }
                            }
                        }
                    } else {
                        String msg = data.has("error") && data.getAsJsonObject("error") != null
                                ? data.getAsJsonObject("error").get("message").getAsString() : "HTTP " + resp.code();
                        responseCallback.accept(label, "[" + msg + "]");
                    }
                }
            }
        } catch (java.net.ConnectException e) {
            throw e; // let caller handle failover
        } catch (Exception e) {
            throw e; // let caller handle failover
        }
    }

    // -- Ollama -------------------------------------------------------
    private void callOllama(String transcript, boolean isQuestion) {
        try { callOllamaInternal(transcript, isQuestion); }
        finally { llmBusy = false; }
    }

    private void callOllamaInternal(String transcript, boolean isQuestion) {
        String userPrompt = buildUserPrompt(transcript, isQuestion);
        JsonObject body = new JsonObject();
        body.addProperty("model", OLLAMA_MODEL);
        body.addProperty("system", getActiveSystemPrompt());
        body.addProperty("prompt", userPrompt);
        body.addProperty("stream", false);
        JsonObject options = new JsonObject();
        options.addProperty("temperature", 0.3);
        options.addProperty("num_predict", 1000);
        body.add("options", options);

        try {
            Request req = new Request.Builder().url(OLLAMA_URL)
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    String answer = data.has("response") ? data.get("response").getAsString().trim() : "";
                    if (!answer.isEmpty() && !answer.equals("...")) {
                        responseCallback.accept(isQuestion ? "Ollama [Q]" : "Ollama", answer);
                        addToHistory(transcript.substring(Math.max(0, transcript.length() - 200)), answer);
                    }
                }
            }
        } catch (java.net.ConnectException e) {
            responseCallback.accept("Ollama", "[Not running. Start: ollama serve]");
        } catch (Exception e) {
            responseCallback.accept("Ollama", "[Error: " + e.getMessage() + "]");
        }
    }

    // -- OpenAI -------------------------------------------------------
    private void callOpenAI(String transcript, boolean isQuestion) {
        try { callOpenAIInternal(transcript, isQuestion); }
        finally { llmBusy = false; }
    }

    private void callOpenAIInternal(String transcript, boolean isQuestion) {
        String userPrompt = buildUserPrompt(transcript, isQuestion);
        String label = isQuestion ? "ChatGPT [Q]" : "ChatGPT";

        JsonObject body = new JsonObject();
        body.addProperty("model", OPENAI_MODEL);
        body.addProperty("max_tokens", 2000);
        body.addProperty("temperature", 0.3);
        body.addProperty("stream", true); // enable streaming
        JsonArray messages = new JsonArray();
        JsonObject sys = new JsonObject(); sys.addProperty("role", "system"); sys.addProperty("content", getActiveSystemPrompt()); messages.add(sys);
        JsonObject usr = new JsonObject(); usr.addProperty("role", "user"); usr.addProperty("content", userPrompt); messages.add(usr);
        body.add("messages", messages);

        String answer = streamOpenAICompatible(OPENAI_URL, "Bearer " + openaiKey, body, label);
        if (answer != null && !answer.isEmpty()) {
            responseCallback.accept(label, answer);
            addToHistory(transcript.substring(Math.max(0, transcript.length() - 200)), answer);
        }
    }

    // -- Gemini -------------------------------------------------------
    private void callGemini(String transcript, boolean isQuestion) {
        try { callGeminiInternal(transcript, isQuestion); }
        finally { llmBusy = false; }
    }

    private void callGeminiInternal(String transcript, boolean isQuestion) {
        String userPrompt = buildUserPrompt(transcript, isQuestion);

        JsonObject body = new JsonObject();

        // system_instruction
        JsonObject sysInstr = new JsonObject();
        JsonArray sysParts = new JsonArray();
        JsonObject sysPart = new JsonObject();
        sysPart.addProperty("text", getActiveSystemPrompt());
        sysParts.add(sysPart);
        sysInstr.add("parts", sysParts);
        body.add("system_instruction", sysInstr);

        // contents (user message)
        JsonArray contents = new JsonArray();
        JsonObject content = new JsonObject();
        JsonArray parts = new JsonArray();
        JsonObject part = new JsonObject();
        part.addProperty("text", userPrompt);
        parts.add(part);
        content.add("parts", parts);
        contents.add(content);
        body.add("contents", contents);

        // config
        JsonObject config = new JsonObject();
        config.addProperty("temperature", 0.3);
        config.addProperty("maxOutputTokens", 1000);
        body.add("generationConfig", config);

        try {
            Request req = new Request.Builder().url(GEMINI_URL + "?key=" + googleKey)
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    if (resp.isSuccessful()) {
                        // BUG-026 fix: null checks before chaining
                        JsonArray candidates = data.getAsJsonArray("candidates");
                        if (candidates != null && candidates.size() > 0) {
                            JsonObject firstCandidate = candidates.get(0).getAsJsonObject();
                            JsonObject contentObj = firstCandidate != null ? firstCandidate.getAsJsonObject("content") : null;
                            JsonArray respParts = contentObj != null ? contentObj.getAsJsonArray("parts") : null;
                            if (respParts != null) {
                                StringBuilder sb = new StringBuilder();
                                for (var rp : respParts) {
                                    JsonObject rpObj = rp.getAsJsonObject();
                                    if (rpObj != null && rpObj.has("text"))
                                        sb.append(rpObj.get("text").getAsString());
                                }
                                String answer = sb.toString().trim();
                                if (!answer.isEmpty() && !answer.equals("...")) {
                                    responseCallback.accept(isQuestion ? "Gemini [Q]" : "Gemini", answer);
                                    addToHistory(transcript.substring(Math.max(0, transcript.length() - 200)), answer);
                                }
                            }
                        }
                    } else {
                        String msg = data.has("error") && data.getAsJsonObject("error") != null
                                ? data.getAsJsonObject("error").get("message").getAsString() : "HTTP " + resp.code();
                        responseCallback.accept("Gemini", "[" + msg + "]");
                    }
                }
            }
        } catch (Exception e) {
            responseCallback.accept("Gemini", "[Error: " + e.getMessage() + "]");
        }
    }

    // -- Claude (Anthropic) ------------------------------------------
    private void callClaude(String transcript, boolean isQuestion) {
        try { callClaudeInternal(transcript, isQuestion); }
        finally { llmBusy = false; }
    }

    private void callClaudeInternal(String transcript, boolean isQuestion) {
        String userPrompt = buildUserPrompt(transcript, isQuestion);
        int tokens = isCodingQuestion(transcript) ? 4000 : 1000;

        // Anthropic Messages API format
        JsonObject body = new JsonObject();
        body.addProperty("model", CLAUDE_MODEL);
        body.addProperty("max_tokens", tokens);
        body.addProperty("temperature", 0.3);
        body.addProperty("system", getActiveSystemPrompt());

        JsonArray messages = new JsonArray();
        JsonObject usr = new JsonObject();
        usr.addProperty("role", "user");
        usr.addProperty("content", userPrompt);
        messages.add(usr);
        body.add("messages", messages);

        try {
            Request req = new Request.Builder().url(CLAUDE_URL)
                    .addHeader("x-api-key", claudeKey)
                    .addHeader("anthropic-version", CLAUDE_API_VERSION)
                    .addHeader("content-type", "application/json")
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    if (resp.isSuccessful()) {
                        // Claude returns { content: [ { type: "text", text: "..." } ] }
                        JsonArray contentArr = data.getAsJsonArray("content");
                        if (contentArr != null && contentArr.size() > 0) {
                            StringBuilder sb = new StringBuilder();
                            for (var block : contentArr) {
                                JsonObject blockObj = block.getAsJsonObject();
                                if (blockObj != null && "text".equals(blockObj.has("type") ? blockObj.get("type").getAsString() : "")) {
                                    if (blockObj.has("text")) sb.append(blockObj.get("text").getAsString());
                                }
                            }
                            String answer = sb.toString().trim();
                            if (!answer.isEmpty() && !answer.equals("...")) {
                                responseCallback.accept(isQuestion ? "Claude [Q]" : "Claude", answer);
                                addToHistory(transcript.substring(Math.max(0, transcript.length() - 200)), answer);
                            }
                        }
                    } else if (resp.code() == 429) {
                        responseCallback.accept("Claude", "[Rate limited -- try again shortly]");
                    } else {
                        // Anthropic error format: { error: { type: "...", message: "..." } }
                        String msg = data.has("error") && data.getAsJsonObject("error") != null
                                ? data.getAsJsonObject("error").get("message").getAsString() : "HTTP " + resp.code();
                        responseCallback.accept("Claude", "[" + msg + "]");
                    }
                }
            }
        } catch (Exception e) {
            responseCallback.accept("Claude", "[Error: " + e.getMessage() + "]");
        }
    }

    // -- Groq (Ultra Fast -- sub-second responses) ---------------------
    private void callGroq(String transcript, boolean isQuestion) {
        try { callGroqInternal(transcript, isQuestion); }
        finally { llmBusy = false; }
    }

    private void callGroqInternal(String transcript, boolean isQuestion) {
        String userPrompt = buildUserPrompt(transcript, isQuestion);
        int tokens = isCodingQuestion(transcript) ? 4000 : 1000;
        String label = isQuestion ? "Groq [Q]" : "Groq";

        JsonObject body = new JsonObject();
        body.addProperty("model", GROQ_MODEL);
        body.addProperty("max_tokens", tokens);
        body.addProperty("temperature", 0.3);
        body.addProperty("stream", true); // enable streaming
        JsonArray messages = new JsonArray();
        JsonObject sys = new JsonObject(); sys.addProperty("role", "system"); sys.addProperty("content", getActiveSystemPrompt()); messages.add(sys);
        JsonObject usr = new JsonObject(); usr.addProperty("role", "user"); usr.addProperty("content", userPrompt); messages.add(usr);
        body.add("messages", messages);

        String answer = streamOpenAICompatible(GROQ_URL, "Bearer " + groqKey, body, label);
        if (answer != null && !answer.isEmpty()) {
            responseCallback.accept(label, answer);
            addToHistory(transcript.substring(Math.max(0, transcript.length() - 200)), answer);
        }
    }

    /**
     * Stream an OpenAI-compatible SSE response (works for Groq, OpenAI, FreeLLM).
     * Calls streamCallback with each partial token as it arrives.
     * Returns the complete accumulated answer.
     */
    private String streamOpenAICompatible(String url, String authHeader, JsonObject body, String label) {
        try {
            Request req = new Request.Builder().url(url)
                    .addHeader("Authorization", authHeader)
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();

            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() == null) return null;

                if (!resp.isSuccessful()) {
                    String errorBody = resp.body().string();
                    try {
                        JsonObject data = JsonParser.parseString(errorBody).getAsJsonObject();
                        String msg = data.has("error") && data.getAsJsonObject("error") != null
                                ? data.getAsJsonObject("error").get("message").getAsString() : "HTTP " + resp.code();
                        responseCallback.accept(label, "[" + msg + "]");
                    } catch (Exception e) {
                        responseCallback.accept(label, "[HTTP " + resp.code() + "]");
                    }
                    return null;
                }

                // Read SSE stream line by line
                StringBuilder fullAnswer = new StringBuilder();
                java.io.BufferedReader reader = new java.io.BufferedReader(resp.body().charStream());
                String line;
                boolean firstToken = true;

                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("data: ")) continue;
                    String data = line.substring(6).trim();
                    if ("[DONE]".equals(data)) break;

                    try {
                        JsonObject chunk = JsonParser.parseString(data).getAsJsonObject();
                        JsonArray choices = chunk.getAsJsonArray("choices");
                        if (choices != null && choices.size() > 0) {
                            JsonObject delta = choices.get(0).getAsJsonObject().getAsJsonObject("delta");
                            if (delta != null && delta.has("content")) {
                                String token = delta.get("content").getAsString();
                                fullAnswer.append(token);

                                // Stream to UI
                                if (streamCallback != null) {
                                    if (firstToken) {
                                        // First token -- send label to create the answer block
                                        streamCallback.accept(label, "[[START]]");
                                        firstToken = false;
                                    }
                                    streamCallback.accept(label, token);
                                }
                            }
                        }
                    } catch (Exception ignored) {}
                }

                if (streamCallback != null && !firstToken) {
                    streamCallback.accept(label, "[[DONE]]");
                }

                return fullAnswer.toString().trim();
            }
        } catch (Exception e) {
            responseCallback.accept(label, "[Error: " + e.getMessage() + "]");
            return null;
        }
    }

    private void callGroqWithCallback(String transcript, boolean isQuestion, BiConsumer<String, String> callback) {
        String userPrompt = buildUserPrompt(transcript, isQuestion);
        int tokens = isCodingQuestion(transcript) ? 4000 : 1000;
        JsonObject body = new JsonObject();
        body.addProperty("model", GROQ_MODEL); body.addProperty("max_tokens", tokens); body.addProperty("temperature", 0.3);
        JsonArray messages = new JsonArray();
        JsonObject sys = new JsonObject(); sys.addProperty("role", "system"); sys.addProperty("content", getActiveSystemPrompt()); messages.add(sys);
        JsonObject usr = new JsonObject(); usr.addProperty("role", "user"); usr.addProperty("content", userPrompt); messages.add(usr);
        body.add("messages", messages);
        try {
            Request req = new Request.Builder().url(GROQ_URL)
                    .addHeader("Authorization", "Bearer " + groqKey)
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json"))).build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.body() != null && resp.isSuccessful()) {
                    JsonObject data = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                    JsonArray choices = data.getAsJsonArray("choices");
                    if (choices != null && choices.size() > 0) {
                        JsonObject msg = choices.get(0).getAsJsonObject().getAsJsonObject("message");
                        if (msg != null && msg.has("content")) {
                            String answer = msg.get("content").getAsString().trim();
                            if (!answer.isEmpty()) callback.accept("Groq", answer);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
    }
}
