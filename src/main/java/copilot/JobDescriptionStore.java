package copilot;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Manages job descriptions -- upload, parse, match against resume, build context.
 * Files stored in ~/.meeting-copilot/job-descriptions/
 */
public class JobDescriptionStore {

    private final Path jdDir;
    private final Map<String, String> jobDescriptions = new LinkedHashMap<>();
    private final DocumentStore documentStore; // for resume access

    public JobDescriptionStore(DocumentStore documentStore) {
        this.documentStore = documentStore;
        jdDir = Path.of(System.getProperty("user.home"), ".meeting-copilot", "job-descriptions");
        try { Files.createDirectories(jdDir); } catch (IOException ignored) {}
        loadAll();
    }

    // -- Load / Add / Remove ------------------------------------------

    public void loadAll() {
        jobDescriptions.clear();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(jdDir)) {
            for (Path file : stream) {
                if (Files.isRegularFile(file)) {
                    try {
                        String content = Files.readString(file);
                        if (!content.isBlank()) {
                            jobDescriptions.put(file.getFileName().toString(), content);
                        }
                    } catch (IOException ignored) {}
                }
            }
        } catch (IOException ignored) {}
    }

    public String addJobDescription(Path sourcePath) throws IOException {
        String name = sourcePath.getFileName().toString();
        Path dest = jdDir.resolve(name);
        Files.copy(sourcePath, dest, StandardCopyOption.REPLACE_EXISTING);

        String content;
        String lower = name.toLowerCase();
        if (lower.endsWith(".pdf") || lower.endsWith(".docx")) {
            // For binary formats, use DocumentStore to extract text
            String docName = documentStore.loadFile(dest);
            if (docName != null) {
                // Get just this document's text from the store, then remove it
                // (we don't want JDs polluting the resume context)
                content = documentStore.buildContext();
                documentStore.removeDocument(docName);
                // Clean up -- just get the text between brackets
                if (content.contains("[" + docName + "]")) {
                    int start = content.indexOf("[" + docName + "]") + docName.length() + 3;
                    content = content.substring(start).trim();
                    if (content.contains("\n...[more truncated]")) {
                        content = content.substring(0, content.indexOf("\n...[more truncated]"));
                    }
                }
            } else {
                content = "Could not extract text from " + name;
            }
        } else {
            content = Files.readString(dest);
        }

        jobDescriptions.put(name, content);
        return name;
    }

    public void addJobDescription(String name, String content) throws IOException {
        Path dest = jdDir.resolve(name);
        Files.writeString(dest, content);
        jobDescriptions.put(name, content);
    }

    public void removeJobDescription(String name) {
        jobDescriptions.remove(name);
        try { Files.deleteIfExists(jdDir.resolve(name)); } catch (IOException ignored) {}
    }

    public List<String> getNames() {
        return new ArrayList<>(jobDescriptions.keySet());
    }

    public String getContent(String name) {
        return jobDescriptions.getOrDefault(name, "");
    }

    // -- Analysis -----------------------------------------------------

    /**
     * Extract key requirements from a job description text.
     * Returns a structured summary for AI context.
     */
    public String extractRequirements(String jdContent) {
        if (jdContent == null || jdContent.isBlank()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("--- JOB DESCRIPTION ANALYSIS ---\n");

        // Find sections with common headers
        String lower = jdContent.toLowerCase();

        // Extract skills mentioned
        Set<String> skills = new LinkedHashSet<>();
        String[] techKeywords = {
                "java", "python", "javascript", "typescript", "react", "angular", "vue",
                "spring", "spring boot", "microservices", "docker", "kubernetes", "aws",
                "azure", "gcp", "sql", "nosql", "mongodb", "postgresql", "mysql",
                "redis", "kafka", "rabbitmq", "rest", "graphql", "git", "ci/cd",
                "agile", "scrum", "terraform", "jenkins", "linux", "node.js",
                "html", "css", ".net", "c#", "go", "rust", "swift", "kotlin",
                "machine learning", "deep learning", "data science", "ai",
                "api", "oauth", "jwt", "testing", "junit", "selenium"
        };
        for (String keyword : techKeywords) {
            if (lower.contains(keyword.toLowerCase())) {
                skills.add(keyword);
            }
        }

        if (!skills.isEmpty()) {
            sb.append("\nRequired Skills: ").append(String.join(", ", skills)).append("\n");
        }

        // Extract experience level
        if (lower.contains("senior") || lower.contains("sr.") || lower.contains("lead")) {
            sb.append("Level: Senior/Lead\n");
        } else if (lower.contains("junior") || lower.contains("jr.") || lower.contains("entry")) {
            sb.append("Level: Junior/Entry\n");
        } else if (lower.contains("mid") || lower.contains("intermediate")) {
            sb.append("Level: Mid-level\n");
        }

        // Years of experience
        for (int y = 1; y <= 20; y++) {
            if (lower.contains(y + " year") || lower.contains(y + "+ year")) {
                sb.append("Experience: ").append(y).append("+ years\n");
                break;
            }
        }

        sb.append("\nFull JD:\n").append(jdContent.length() > 2000 ? jdContent.substring(0, 2000) + "..." : jdContent);
        return sb.toString();
    }

    /**
     * Match resume content against job description to find gaps.
     */
    public String matchAgainstResume(String jdName) {
        String jdContent = getContent(jdName);
        if (jdContent.isBlank()) return "No job description content found.";

        String resumeContext = documentStore.buildContext();
        if (resumeContext.isBlank()) return "No resume loaded. Upload your resume first.";

        String jdLower = jdContent.toLowerCase();
        String resumeLower = resumeContext.toLowerCase();

        // Check which required skills are in the resume
        String[] techKeywords = {
                "java", "python", "javascript", "typescript", "react", "angular", "vue",
                "spring", "spring boot", "microservices", "docker", "kubernetes", "aws",
                "azure", "gcp", "sql", "nosql", "mongodb", "postgresql", "mysql",
                "redis", "kafka", "rabbitmq", "rest", "graphql", "git", "ci/cd",
                "agile", "scrum", "terraform", "jenkins", "linux", "node.js"
        };

        List<String> matched = new ArrayList<>();
        List<String> missing = new ArrayList<>();

        for (String keyword : techKeywords) {
            if (jdLower.contains(keyword.toLowerCase())) {
                if (resumeLower.contains(keyword.toLowerCase())) {
                    matched.add(keyword);
                } else {
                    missing.add(keyword);
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("=== Resume vs Job Description Match ===\n\n");
        sb.append("[OK]  Matching skills (").append(matched.size()).append("): ");
        sb.append(matched.isEmpty() ? "None found" : String.join(", ", matched)).append("\n\n");
        sb.append("[Missing] Missing/Not mentioned (").append(missing.size()).append("): ");
        sb.append(missing.isEmpty() ? "None -- great match!" : String.join(", ", missing)).append("\n\n");

        if (!missing.isEmpty()) {
            sb.append(" Suggestions:\n");
            for (String skill : missing) {
                sb.append("  - Research and prepare to discuss ").append(skill).append(" experience\n");
            }
        }

        int total = matched.size() + missing.size();
        if (total > 0) {
            int pct = (matched.size() * 100) / total;
            sb.append("\n[Score] Match score: ").append(pct).append("% (").append(matched.size()).append("/").append(total).append(" skills)\n");
        }

        return sb.toString();
    }

    /**
     * Build AI context from active job description.
     */
    public String buildContext() {
        if (jobDescriptions.isEmpty()) return "";
        // Use the most recently added JD
        String lastName = "";
        String lastContent = "";
        for (var entry : jobDescriptions.entrySet()) {
            lastName = entry.getKey();
            lastContent = entry.getValue();
        }
        return "\n--- Active Job Description [" + lastName + "] ---\n"
                + (lastContent.length() > 1500 ? lastContent.substring(0, 1500) + "..." : lastContent)
                + "\n";
    }

    public Path getJdDir() { return jdDir; }
}
