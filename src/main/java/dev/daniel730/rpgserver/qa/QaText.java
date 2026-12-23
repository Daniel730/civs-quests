package dev.daniel730.rpgserver.qa;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** What may be written about what players type and read. Passwords and private messages never are. */
final class QaText {

    static final int MAX = 300;
    static final String HIDDEN = "[oculto]";

    private static final Set<String> PASSWORD = Set.of("login", "l", "log", "register", "reg", "unregister", "unreg",
            "changepassword", "changepass", "changepw", "cp", "email", "totp", "2fa", "captcha", "authme", "verification");
    private static final Set<String> PRIVATE = Set.of("msg", "w", "m", "t", "pm", "tell", "whisper", "r", "reply",
            "er", "ereply", "emsg", "etell", "ewhisper", "epm", "mail", "email", "teammsg", "tm");
    /** Essentials shows a private message as "[me -> Name] text". */
    private static final Pattern PRIVATE_LINE = Pattern.compile("^\\W{0,3}[^\\]\\n]{1,40}\\s(?:->|→|»)\\s[^\\]\\n]{1,40}\\].*",
            Pattern.DOTALL);
    private static final Pattern LEGACY_COLOR = Pattern.compile("§.");
    private static final Pattern IP = Pattern.compile("\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)*");
    private static final Pattern LETTER = Pattern.compile("\\p{L}{2}");

    private QaText() { }

    /** The label alone, without slash or plugin prefix. */
    static String label(String command) {
        String first = command.strip().split("\\s+", 2)[0];
        first = first.startsWith("/") ? first.substring(1) : first;
        return first.substring(first.lastIndexOf(':') + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * @param refused another plugin cancelled the command. AuthMe does so before the login, when a mistyped
     *                "/lgin password" would otherwise be written down.
     */
    static String command(String command, boolean refused) {
        String text = command.strip();
        String label = label(text);
        int space = text.indexOf(' ');
        if (space > 0 && (refused || PASSWORD.contains(label) || PRIVATE.contains(label))) {
            return cut(text.substring(0, space)) + " " + HIDDEN;
        }
        return cut(text);
    }

    /** Text the player saw, or null when there is nothing to read in it. */
    static String shown(String text) {
        String plain = LEGACY_COLOR.matcher(text).replaceAll("").strip();
        if (!LETTER.matcher(plain).find()) {
            return null;
        }
        return PRIVATE_LINE.matcher(plain).matches() ? "[mensagem privada]" : cut(IP.matcher(plain).replaceAll("[ip]"));
    }

    /** The same message with other numbers counts as the same. */
    static String signature(String text) {
        return NUMBER.matcher(text).replaceAll("#");
    }

    private static String cut(String text) {
        return text.length() <= MAX ? text : text.substring(0, MAX) + "…";
    }
}
