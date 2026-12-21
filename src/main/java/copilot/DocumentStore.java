package copilot;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Manages user documents (resume, notes). Supports txt, md, docx, pdf.
 */
public class DocumentStore {

    private static final Set<String> SUPPORTED = Set.of(
            ".txt", ".md", ".json", ".yml", ".yaml", ".docx", ".pdf", ".doc",
            ".java", ".xml", ".properties", ".html", ".csv", ".sql", ".py", ".js", ".ts", ".gradle"
    );

    private final Path docsDir;
    private final Map<String, String> documents = new LinkedHashMap<>();

    public DocumentStore() {
        docsDir = Path.of(System.getProperty("user.home"), ".meeting-copilot", "documents");
        try { Files.createDirectories(docsDir); } catch (IOException ignored) {}
        loadAll();
    }

    public void loadAll() {
        documents.clear();
        // Load from documents dir
        loadFromDir(docsDir);
    }

    /**
     * Load files from any directory (for workspace/project files).
     */
    public void loadFromDir(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) return;
        try (var stream = Files.list(dir)) {
            stream.filter(p -> !Files.isDirectory(p))
                    .filter(p -> {
                        String name = p.getFileName().toString().toLowerCase();
                        return SUPPORTED.stream().anyMatch(name::endsWith);
                    })
                    .sorted()
                    .forEach(p -> {
                        try {
                            String content = readFile(p);
                            if (content != null && !content.isBlank()) {
                                documents.put(p.getFileName().toString(), content);
                            }
                        } catch (Exception e) {
                            System.err.println("Failed to read " + p.getFileName() + ": " + e.getMessage());
                        }
                    });
        } catch (IOException ignored) {}
    }

    /**
     * Load a single file from any path.
     */
    public String loadFile(Path filePath) {
        try {
            String content = readFile(filePath);
            if (content != null && !content.isBlank()) {
                documents.put(filePath.getFileName().toString(), content);
                return filePath.getFileName().toString();
            }
        } catch (Exception e) {
            System.err.println("Failed to read " + filePath + ": " + e.getMessage());
        }
        return null;
    }

    /**
     * Read any supported file format and return plain text.
     */
    private String readFile(Path path) throws IOException {
        String name = path.getFileName().toString().toLowerCase();

        if (name.endsWith(".docx")) {
            return readDocx(path);
        } else if (name.endsWith(".pdf")) {
            return readPdf(path);
        } else {
            return Files.readString(path);
        }
    }

    private String readDocx(Path path) throws IOException {
        try (InputStream is = Files.newInputStream(path);
             XWPFDocument doc = new XWPFDocument(is)) {
            StringBuilder sb = new StringBuilder();
            for (XWPFParagraph para : doc.getParagraphs()) {
                String text = para.getText();
                if (text != null && !text.isBlank()) {
                    sb.append(text).append("\n");
                }
            }
            return sb.toString();
        }
    }

    private String readPdf(Path path) throws IOException {
        try (PDDocument doc = Loader.loadPDF(path.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            return stripper.getText(doc);
        }
    }

    public String addDocument(Path sourcePath) throws IOException {
        String name = sourcePath.getFileName().toString();
        Path dest = docsDir.resolve(name);
        Files.copy(sourcePath, dest, StandardCopyOption.REPLACE_EXISTING);
        String content = readFile(dest);
        if (content != null && !content.isBlank()) {
            documents.put(name, content);
        }
        return name;
    }

    public void addDocument(String name, String content) throws IOException {
        Path dest = docsDir.resolve(name);
        Files.writeString(dest, content);
        documents.put(name, content);
    }

    public void removeDocument(String name) {
        documents.remove(name);
        try { Files.deleteIfExists(docsDir.resolve(name)); } catch (IOException ignored) {}
    }

    public List<String> getDocumentNames() {
        return new ArrayList<>(documents.keySet());
    }

    public String buildContext() {
        if (documents.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("\n\n--- User Documents ---\n");
        int totalMax = 4000;
        for (var entry : documents.entrySet()) {
            String content = entry.getValue();
            if (content.length() > 2000) content = content.substring(0, 2000) + "...[truncated]";
            sb.append("\n[").append(entry.getKey()).append("]\n").append(content).append("\n");
            if (sb.length() > totalMax) { sb.append("\n...[more truncated]\n"); break; }
        }
        return sb.toString();
    }

    public Path getDocsDir() { return docsDir; }
}
