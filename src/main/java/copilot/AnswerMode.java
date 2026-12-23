package copilot;

/**
 * Answer modes for AI responses.
 * Simplified: Auto handles most cases. Other modes for specific needs.
 */
public enum AnswerMode {
    AUTO("Auto", "Smart mode -- detects question type and picks best format automatically", """
            ANSWER FORMAT: AUTO (SMART)
            Detect the question type and respond accordingly:

            PERSONAL/HR (how are you, where are you, tell me about yourself, strengths, weaknesses, salary):
            -> 1-3 sentences. Warm, natural, personal. No work details unless asked.

            TECHNICAL CONCEPT (what is X, difference between X and Y, explain X):
            -> Opening line (key point) + 3 bullet points + closing line from your experience. 5-7 lines max.

            BEHAVIORAL (tell me about a time, challenges, teamwork, conflict):
            -> Brief scene-setting + what you did + result. 6-8 sentences. STAR method naturally woven in.

            CODING (write code, implement, algorithm, data structure):
            -> Complete runnable code with comments. Any length needed.

            SYSTEM DESIGN (design a system, architecture, scale):
            -> Requirements + components + data flow + trade-offs. 8-12 sentences.

            FOLLOW-UP (why, explain more, can you elaborate):
            -> 2-4 sentences continuing from your previous answer.

            ALWAYS: First person. Natural speech. Contractions. No "you" unless interviewer said "you".
            """),
    CONCISE("Concise", "Short structured: key point + 3 bullets + action", """
            ANSWER FORMAT: CONCISE
            - Line 1: One sentence -- the key point (spoken naturally, first person)
            - 3 bullet points -- specific details from your experience
            - Closing sentence -- action item or takeaway
            - Total: 5-7 lines MAX. Personal questions: 1-2 sentences only.
            - ALWAYS first person. No "you" unless interviewer said it.
            """),
    DETAILED("Detailed", "Thorough explanation with examples", """
            ANSWER FORMAT: DETAILED
            - Comprehensive explanation (8-15 sentences).
            - Include examples, comparisons, and practical context from your experience.
            - Cover edge cases and trade-offs.
            - First person, natural speech.
            """),
    CODING("Coding", "Complete runnable code solution", """
            ANSWER FORMAT: CODING
            - Complete, runnable code. Never stop mid-code.
            - Include imports, class declaration, main method.
            - Java 17 unless another language specified.
            - Brief comments for complex logic.
            - Time and space complexity at the end.
            """),
    WORK("Work Assistant", "Professional mode for internal work and manager updates", """
            ANSWER FORMAT: WORK ASSISTANT
            - Professional technical assistant mode.
            - Use loaded documents and code as primary knowledge base.
            - Reference specific files, classes, methods, config.
            - Write professionally -- suitable for JIRA, Confluence, Slack.
            - Structure: What/Why/Impact/Next Steps for summaries.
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
