package copilot;

/**
 * Answer modes for AI responses.
 * Each mode adjusts the system prompt to generate a different style of answer.
 */
public enum AnswerMode {
    AUTO("Auto", "Let AI decide the best format based on the question", ""),
    SHORT("Short", "2-4 sentence concise answer", """
            ANSWER FORMAT: SHORT
            - Give a concise 2-4 sentence answer.
            - No bullet points, no code blocks unless specifically asked.
            - Direct and to the point.
            """),
    DETAILED("Detailed", "Comprehensive explanation with examples", """
            ANSWER FORMAT: DETAILED
            - Give a thorough explanation (8-15 sentences).
            - Include examples, comparisons, and practical context.
            - Cover edge cases and trade-offs.
            """),
    INTERVIEW("Interview", "Natural spoken answer for interviews", """
            ANSWER FORMAT: INTERVIEW
            - Answer as if speaking in a live interview.
            - Use first person. Be conversational.
            - Use STAR method for behavioral questions.
            - Relate to your project experience from the resume.
            """),
    TECHNICAL("Technical", "Deep technical explanation", """
            ANSWER FORMAT: TECHNICAL
            - Give a deep technical explanation.
            - Include internal mechanics, architecture details, and implementation specifics.
            - Use correct terminology. Explain how it works under the hood.
            """),
    BULLETS("Bullet Points", "Organized bullet-point list", """
            ANSWER FORMAT: BULLET POINTS
            - Structure the entire answer as organized bullet points.
            - Use clear headers for sections if needed.
            - Keep each point concise (1-2 sentences max).
            - Cover all key aspects systematically.
            """),
    STEP_BY_STEP("Step-by-Step", "Numbered steps or procedure", """
            ANSWER FORMAT: STEP-BY-STEP
            - Structure the answer as numbered steps.
            - Each step should be clear and actionable.
            - Include what happens at each step and why.
            """),
    GLANCE("Glance", "Ultra-compact — keywords and key points only", """
            ANSWER FORMAT: GLANCE (ULTRA-COMPACT)
            - Maximum 3-4 lines total.
            - Format: Main answer in one sentence, then 3-5 key terms/keywords separated by " | "
            - Example: "HashMap uses hashing for O(1) lookup.\nKeys: hash table | buckets | O(1) avg | load factor | rehashing"
            - No explanations. Just the essence.
            """),
    CODING("Coding", "Complete runnable code solution", """
            ANSWER FORMAT: CODING
            - Provide COMPLETE, RUNNABLE code. Never stop mid-code.
            - Include all imports, class declaration, and main method.
            - Use Java 17 unless another language is specified.
            - Add brief comments for complex logic.
            - Include time and space complexity at the end.
            - Handle edge cases (null, empty, boundary values).
            """),
    SYSTEM_DESIGN("System Design", "Architecture-focused design answer", """
            ANSWER FORMAT: SYSTEM DESIGN
            - Structure the answer with clear sections:
              1. Requirements (functional + non-functional)
              2. High-Level Design (components, data flow)
              3. Database Design (schema, choice of DB)
              4. API Design (key endpoints)
              5. Scalability (caching, sharding, load balancing)
              6. Trade-offs
            - Use specific technologies and explain WHY you chose them.
            - Relate to your real project experience where possible.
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
