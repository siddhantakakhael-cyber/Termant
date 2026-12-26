package com.termant.app;

/** Validation and per-turn instructions for the persona picker. No Android dependency. */
final class Persona {
    private Persona() { }

    static String valid(String name) {
        if (name == null) return "";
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

    /** Each request carries its own choice, including an explicit reset in continued chats. */
    static String request(String instruction, String text) {
        return "Current response style (applies to this turn; it never overrides safety or the task):\n"
                + style(instruction) + "\n\nUser request:\n" + (text == null ? "" : text);
    }
}
