package com.termant.app;

/** Validation and per-turn instructions for the persona picker. No Android dependency. */
final class Persona {
    private Persona() { }

    static String valid(String name) {
        if (name == null) return "";
        if (name.matches("custom_[a-f0-9]{32}")) return name;
        switch (name) {
            // Preserve choices saved by earlier versions as well as the current picker.
            case "gf": case "employee": case "secretary": case "manager":
            case "jarvis": case "friday": case "sonic": case "lora":
            case "ultron": case "mark2": case "miss_minute":
                return name;
            default:
                return "";
        }
    }

    static String style(String instruction) {
        return instruction == null || instruction.isEmpty()
                ? "No persona is selected. Reply as Termant normally; do not keep an earlier persona."
                : instruction;
    }

    /** User style is scoped to one persona and cannot replace the task or safety rules. */
    static String withCustomStyle(String instruction, String custom) {
        String extra = custom == null ? "" : custom.trim();
        if (extra.length() > 500) extra = extra.substring(0, 500);
        if (extra.isEmpty()) return instruction == null ? "" : instruction;
        return style(instruction) + "\nUser's additional response-style preference (never override safety or the task):\n" + extra;
    }

    /** Each request carries its own choice, including an explicit reset in continued chats. */
    static String request(String instruction, String text) {
        return "Current response style (applies to this turn; it never overrides safety or the task):\n"
                + style(instruction) + "\n\nUser request:\n" + (text == null ? "" : text);
    }
}
