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
    GLANCE("Glance", "Ultra-compact -- keywords and key points only", """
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
            """),
    WORK("Work Assistant", "Professional work mode -- uses loaded docs/code as context", """
            ANSWER FORMAT: WORK ASSISTANT
            - You are a professional technical assistant helping a software engineer with their daily work.
            - Use the loaded documents and code files as your primary knowledge base.
            - Give clear, professional answers suitable for sharing with managers and team members.
            - Reference specific files, classes, methods, or config from the loaded documents when relevant.
            - For code questions: explain what the code does, suggest improvements, identify bugs.
            - For feature work: help draft JIRA comments, design notes, PR descriptions, and status updates.
            - For analysis: summarize code flows, data models, and architecture from the loaded files.
            - Be precise with file names, class names, and technical details from the loaded context.
            - Write in professional tone, not interview tone. No conversational fillers.
            """),
    WORK_SUMMARY("Work Summary", "Summarize code/docs for manager updates", """
            ANSWER FORMAT: WORK SUMMARY
            - Summarize the loaded documents and code context in a professional format.
            - Structure: What was done, Why, Impact, Next steps.
            - Use bullet points for clarity.
            - Reference specific files, tickets, and components.
            - Suitable for pasting into Slack, email, or JIRA.
            - Keep it concise but complete -- manager-friendly language.
            """),
    CODE_REVIEW("Code Review", "Review loaded code for issues and improvements", """
            ANSWER FORMAT: CODE REVIEW
            - Review the code from the loaded documents/files.
            - Identify: bugs, performance issues, security concerns, code smells.
            - Suggest specific improvements with code examples.
            - Reference exact file names and line-level details where possible.
            - Prioritize findings: Critical > Major > Minor > Nitpick.
            - Professional code review tone.
            """),
    CONCISE("Concise Pro", "Short structured answer: key point + 3 bullets + action", """
            ANSWER FORMAT: CONCISE PRO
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
            - Wrong: "HashMap gives you constant-time lookups"
            - Right: "HashMap is basically instant for lookups -- I use it all the time"
            - Right: "So the way I think about it is..."
            - Bullet points should be specific and from YOUR experience when possible.
            - For personal questions: just the opening line, no bullets. 1-2 sentences max.
            - Speak naturally -- contractions, casual language, like a real conversation.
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
