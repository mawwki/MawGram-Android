package com.exteragram.messenger.maw;

import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Decorative spans on a validated excerpt. Never cache document text or resolve markup targets. */
final class MawPreviewStyles {
    enum Kind { BOLD, ITALIC, CODE, KEYWORD, NUMBER, STRING, COMMENT }

    interface Sink {
        void add(Kind kind, int start, int end);
    }

    static void apply(String text, String extension, Sink sink) {
        switch (extension) {
            case "txt": case "log": case "csv":
                return;
            case "md": case "markdown":
                markdown(text, sink);
                return;
            default:
                code(text, extension, sink);
        }
    }

    private static final Pattern HEADING = Pattern.compile(" {0,3}#{1,6} +(.+)");
    private static final Pattern INLINE = Pattern.compile(
            "(?<!\\\\)`([^`]+)`|(?<![\\\\\\p{L}\\p{N}_*])(\\*\\*|__|\\*|_)(?![\\s*_])(.+?)(?<![\\s\\\\])\\2(?![\\p{L}\\p{N}_*])");

    private static void markdown(String text, Sink sink) {
        String fence = null;
        int start = 0;
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (fence != null) {
                if (trimmed.startsWith(fence)) fence = null;
                else if (!trimmed.isEmpty()) sink.add(Kind.CODE, start, start + line.length());
            } else if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                fence = trimmed.substring(0, 3);
            } else {
                Matcher heading = HEADING.matcher(line);
                if (heading.matches()) sink.add(Kind.BOLD, start + heading.start(1), start + heading.end(1));
                Matcher m = INLINE.matcher(line);
                while (m.find()) {
                    if (m.start(1) >= 0) {
                        sink.add(Kind.CODE, start + m.start(1), start + m.end(1));
                    } else {
                        Kind kind = m.group(2).length() == 2 ? Kind.BOLD : Kind.ITALIC;
                        sink.add(kind, start + m.start(3), start + m.end(3));
                    }
                }
            }
            start += line.length() + 1;
        }
    }

    private static final Pattern KEYWORDS = Pattern.compile(
            "as|async|await|break|case|catch|class|const|continue|def|default|do|double|else|enum|export|extends"
            + "|false|final|float|for|from|fun|func|function|if|import|in|include|int|interface|let|long|new"
            + "|none|null|object|override|package|private|protected|public|return|select|static|struct|switch"
            + "|this|throw|true|try|type|val|var|void|when|where|while|with|yield");
    private static final Pattern TOKEN = Pattern.compile(
            "[a-zA-Z_][a-zA-Z_0-9]*|[0-9]+(?:\\.[0-9]+)?|[\"'`#]|//|/\\*|--");

    private static void code(String text, String extension, Sink sink) {
        boolean hash = Arrays.asList("py", "rb", "sh", "ps1", "yaml", "yml", "toml", "ini", "conf", "cfg").contains(extension);
        boolean dash = "sql".equals(extension) || "lua".equals(extension);
        Matcher m = TOKEN.matcher(text);
        int end = 0;
        while (m.find(end)) {
            int start = m.start();
            end = m.end();
            char first = text.charAt(start);
            if (first == '"' || first == '\'' || first == '`') {
                while (end < text.length() && text.charAt(end) != '\n') {
                    char c = text.charAt(end++);
                    if (c == first) break;
                    if (c == '\\' && end < text.length() && text.charAt(end) != '\n') end++;
                }
                sink.add(Kind.STRING, start, end);
            } else if (hash && first == '#' || dash && first == '-' || !hash && !dash && text.startsWith("//", start)) {
                int newline = text.indexOf('\n', end);
                end = newline < 0 ? text.length() : newline;
                sink.add(Kind.COMMENT, start, end);
            } else if (!hash && text.startsWith("/*", start)) {
                int close = text.indexOf("*/", end);
                end = close < 0 ? text.length() : close + 2;
                sink.add(Kind.COMMENT, start, end);
            } else if (Character.isDigit(first)) {
                sink.add(Kind.NUMBER, start, end);
            } else if (KEYWORDS.matcher(m.group().toLowerCase(Locale.ROOT)).matches()) {
                sink.add(Kind.KEYWORD, start, end);
            }
        }
    }
}
