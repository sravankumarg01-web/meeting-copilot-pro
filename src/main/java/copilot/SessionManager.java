package copilot;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Manages sessions -- save, load, search, export.
 * Each session is a JSON file in ~/.meeting-copilot/sessions/
 */
public class SessionManager {

    private static final DateTimeFormatter FILE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final DateTimeFormatter DISPLAY_FMT = DateTimeFormatter.ofPattern("MMM dd, yyyy HH:mm");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path sessionsDir;
    private Session currentSession;

    public SessionManager() {
        sessionsDir = Path.of(System.getProperty("user.home"), ".meeting-copilot", "sessions");
        try { Files.createDirectories(sessionsDir); } catch (IOException ignored) {}
    }

    // - Session lifecycle ----------------------

    public Session startNew() {
        currentSession = new Session();
        currentSession.id = UUID.randomUUID().toString().substring(0, 8);
        currentSession.startTime = System.currentTimeMillis();
        currentSession.status = "active";
        return currentSession;
    }

    public Session getCurrent() { return currentSession; }

    public void pause() {
        if (currentSession != null) {
            currentSession.status = "paused";
            save(currentSession);
        }
    }

    public void resume() {
        if (currentSession != null) {
            currentSession.status = "active";
        }
    }

    public void end() {
        if (currentSession != null) {
            currentSession.endTime = System.currentTimeMillis();
            currentSession.status = "ended";
            save(currentSession);
            currentSession = null;
        }
    }

    // - Transcript & Answer tracking -----------------

    public void addTranscript(String text) {
        if (currentSession == null) return;
        currentSession.transcripts.add(new TimestampedEntry(System.currentTimeMillis(), text));
    }

    public void addAnswer(String provider, String question, String answer) {
        if (currentSession == null) return;
        QAEntry qa = new QAEntry();
        qa.timestamp = System.currentTimeMillis();
        qa.provider = provider;
        qa.question = question;
        qa.answer = answer;
        currentSession.answers.add(qa);
    }

    public void markImportant(int answerIndex) {
        if (currentSession != null && answerIndex < currentSession.answers.size()) {
            currentSession.answers.get(answerIndex).important = true;
        }
    }

    // - Persistence -------------------------

    public void save(Session session) {
        if (session == null) return;
        try {
            String filename = "session_" + formatTime(session.startTime, FILE_FMT) + "_" + session.id + ".json";
            Path file = sessionsDir.resolve(filename);
            Files.writeString(file, GSON.toJson(session));
        } catch (IOException e) {
            System.err.println("[SessionManager] Save failed: " + e.getMessage());
        }
    }

    public void autoSave() {
        if (currentSession != null && "active".equals(currentSession.status)) {
            save(currentSession);
        }
    }

    public List<SessionSummary> listSessions() {
        List<SessionSummary> list = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(sessionsDir, "session_*.json")) {
            for (Path file : stream) {
                try {
                    String json = Files.readString(file);
                    JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
                    SessionSummary s = new SessionSummary();
                    s.filename = file.getFileName().toString();
                    s.id = obj.has("id") ? obj.get("id").getAsString() : "?";
                    s.startTime = obj.has("startTime") ? obj.get("startTime").getAsLong() : 0;
                    s.endTime = obj.has("endTime") ? obj.get("endTime").getAsLong() : 0;
                    s.status = obj.has("status") ? obj.get("status").getAsString() : "unknown";
                    s.transcriptCount = obj.has("transcripts") ? obj.getAsJsonArray("transcripts").size() : 0;
                    s.answerCount = obj.has("answers") ? obj.getAsJsonArray("answers").size() : 0;
                    list.add(s);
                } catch (Exception ignored) {}
            }
        } catch (IOException ignored) {}
        list.sort((a, b) -> Long.compare(b.startTime, a.startTime)); // newest first
        return list;
    }

    public Session loadSession(String filename) {
        try {
            Path file = sessionsDir.resolve(filename);
            String json = Files.readString(file);
            return GSON.fromJson(json, Session.class);
        } catch (Exception e) {
            System.err.println("[SessionManager] Load failed: " + e.getMessage());
            return null;
        }
    }

    public boolean deleteSession(String filename) {
        try {
            return Files.deleteIfExists(sessionsDir.resolve(filename));
        } catch (IOException e) { return false; }
    }

    public void deleteAll() {
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(sessionsDir, "session_*.json")) {
            for (Path file : stream) {
                try { Files.delete(file); } catch (IOException ignored) {}
            }
        } catch (IOException ignored) {}
    }

    // - Search ----------------------------

    public List<SessionSummary> search(String query) {
        if (query == null || query.isBlank()) return listSessions();
        String lower = query.toLowerCase();
        return listSessions().stream()
                .filter(s -> {
                    Session full = loadSession(s.filename);
                    if (full == null) return false;
                    // Search in transcripts
                    for (TimestampedEntry t : full.transcripts) {
                        if (t.text.toLowerCase().contains(lower)) return true;
                    }
                    // Search in answers
                    for (QAEntry qa : full.answers) {
                        if (qa.question.toLowerCase().contains(lower) || qa.answer.toLowerCase().contains(lower)) return true;
                    }
                    return false;
                })
                .collect(Collectors.toList());
    }

    // - Export ----------------------------

    public String exportAsText(Session session) {
        StringBuilder sb = new StringBuilder();
        sb.append("===========================================\n");
        sb.append("  MeetingCopilot Session Export\n");
        sb.append("  Session: ").append(session.id).append("\n");
        sb.append("  Started: ").append(formatTime(session.startTime, DISPLAY_FMT)).append("\n");
        if (session.endTime > 0) {
            sb.append("  Ended: ").append(formatTime(session.endTime, DISPLAY_FMT)).append("\n");
            long mins = (session.endTime - session.startTime) / 60000;
            sb.append("  Duration: ").append(mins).append(" minutes\n");
        }
        sb.append("===========================================\n\n");

        sb.append("- TRANSCRIPT ---------------\n\n");
        for (TimestampedEntry t : session.transcripts) {
            sb.append("[").append(formatTime(t.timestamp, DateTimeFormatter.ofPattern("HH:mm:ss"))).append("] ");
            sb.append(t.text).append("\n");
        }

        sb.append("\n- QUESTIONS & ANSWERS -----------\n\n");
        int i = 1;
        for (QAEntry qa : session.answers) {
            sb.append("Q").append(i).append(qa.important ? " *" : "").append(": ").append(qa.question).append("\n");
            sb.append("A").append(i).append(" [").append(qa.provider).append("]: ").append(qa.answer).append("\n\n");
            i++;
        }

        return sb.toString();
    }

    // - Helpers ----------------------------

    private String formatTime(long millis, DateTimeFormatter fmt) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault()).format(fmt);
    }

    public static String formatDisplayTime(long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
                .format(DISPLAY_FMT);
    }

    // - Data classes -------------------------

    public static class Session {
        public String id;
        public long startTime;
        public long endTime;
        public String status; // active, paused, ended
        public List<TimestampedEntry> transcripts = new ArrayList<>();
        public List<QAEntry> answers = new ArrayList<>();
    }

    public static class TimestampedEntry {
        public long timestamp;
        public String text;
        public TimestampedEntry() {}
        public TimestampedEntry(long timestamp, String text) {
            this.timestamp = timestamp;
            this.text = text;
        }
    }

    public static class QAEntry {
        public long timestamp;
        public String provider;
        public String question;
        public String answer;
        public boolean important;
    }

    public static class SessionSummary {
        public String filename;
        public String id;
        public long startTime;
        public long endTime;
        public String status;
        public int transcriptCount;
        public int answerCount;

        @Override
        public String toString() {
            String time = formatDisplayTime(startTime);
            long mins = endTime > 0 ? (endTime - startTime) / 60000 : 0;
            return String.format("[%s] %s -- %d Q&A, %d transcripts%s",
                    id, time, answerCount, transcriptCount,
                    mins > 0 ? " (" + mins + "m)" : "");
        }
    }
}
