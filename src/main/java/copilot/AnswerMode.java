package copilot;

/**
 * Answer modes for AI responses.
 */
public enum AnswerMode {
    AUTO("Auto", "Natural spoken answer, AI picks the best format", ""),
    CONCISE("Concise", "Short structured: key point + 3 bullets + action", """
            ANSWER FORMAT: CONCISE
            - Structure EVERY answer exactly like this:
              Line 1: One sentence -- the key point / direct answer (spoken naturally, first person)
              Line 2: (blank)
              Line 3: - First specific point or detail
              Line 4: - Second specific point or detail
              Line 5: - Third specific point or detail
              Line 6: (blank)
              Line 7: One closing sentence -- action item or key takeaway from YOUR experience
            - Total answer: 5-7 lines MAX. No more. Ever.
            - ALWAYS speak as "I" (first person). You ARE the candidate.
            - NEVER say "you" unless the interviewer's question contains "you" or "your".
            - For personal questions: just the opening line, no bullets. 1-2 sentences max.
            - Speak naturally -- contractions, casual language, like a real conversation.
            """),
    DETAILED("Detailed", "Thorough explanation with examples", """
            ANSWER FORMAT: DETAILED
            - Give a thorough explanation (8-15 sentences).
            - Include examples, comparisons, and practical context from your experience.
            - Cover edge cases and trade-offs.
            - First person. Natural speech.
            """),
    CODING("Coding", "Complete runnable code solution", """
            ANSWER FORMAT: CODING
            - Provide COMPLETE, RUNNABLE code. Never stop mid-code.
            - Include all imports, class declaration, and main method.
            - Use Java 17 unless another language is specified.
            - Add brief comments for complex logic.
            - Include time and space complexity at the end.
            """),
    WORK("Work Mode", "Professional assistant for internal work", """
            ANSWER FORMAT: WORK ASSISTANT
            - You are a professional technical assistant helping a software engineer.
            - Use loaded documents and code files as your primary knowledge base.
            - Give clear, professional answers suitable for sharing with managers.
            - Reference specific files, classes, methods from loaded documents.
            - Write in professional tone, not interview tone.
            """);

    public final String label;
    public final String description;
    public final String promptSuffix;

    AnswerMode(String label, String description, String promptSuffix) {
        this.label = label;
        this.description = description;
        this.promptSuffix = promptSuffix;
    }

    @Override
    public String toString() { return label; }
}
