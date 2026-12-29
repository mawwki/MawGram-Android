package com.exteragram.messenger.maw;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Plain text only. No document parsers, WebView, URL spans or plugin loaders. */
final class MawPreviewText {
    static final int MAX_BYTES = 64 * 1024;
    static final int MAX_LINES = 6;
    private static final int MAX_CHARS = 640;
    private static final Set<String> EXTENSIONS = new HashSet<>(Arrays.asList(
            "txt", "log", "md", "markdown", "py", "js", "mjs", "ts", "tsx", "jsx", "json", "c", "h",
            "cpp", "cc", "hpp", "cs", "java", "kt", "kts", "go", "rs", "swift", "rb", "php", "lua",
            "sh", "ps1", "bat", "cmd", "html", "xml", "css", "scss", "sql", "yml", "yaml", "toml",
            "ini", "cfg", "conf", "csv", "diff", "patch", "cmake", "gradle", "dart", "vue"));

    static String extension(String name, String mime) {
        if (name == null || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
            return null;
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || name.length() - dot > 9) {
            return null;
        }
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!EXTENSIONS.contains(ext)) {
            return null;
        }
        if (mime != null && !mime.isEmpty()) {
            int end = mime.indexOf(';');
            String type = (end < 0 ? mime : mime.substring(0, end)).trim().toLowerCase(Locale.ROOT);
            if (!type.startsWith("text/") && !type.equals("application/octet-stream")
                    && !type.equals("application/json") && !type.equals("application/xml")
                    && !type.equals("application/javascript") && !type.equals("application/typescript")
                    && !type.equals("application/x-sh") && !type.equals("application/x-python")
                    && !type.equals("application/sql") && !type.equals("application/yaml")) {
                return null;
            }
        }
        return ext;
    }

    static String read(File directory, File file, long size, String extension) {
        if (directory == null || file == null || size <= 0 || size > MAX_BYTES
                || !directory.equals(file.getParentFile()) || !extension.equals(extension(file.getName(), null))) {
            return null;
        }
        try {
            // Only regular, completed files directly in a Telegram media directory.
            File child = new File(directory.getCanonicalFile(), file.getName());
            if (!child.equals(file.getCanonicalFile()) || !child.isFile() || child.length() != size) {
                return null;
            }
            byte[] bytes = new byte[(int) size];
            try (DataInputStream in = new DataInputStream(new FileInputStream(child))) {
                in.readFully(bytes);
                if (in.read() != -1) {
                    return null;
                }
            }
            // Validate the entire file, including any bytes after the visible excerpt.
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\uFFFD' || (c >= '\u202a' && c <= '\u202e') || (c >= '\u2066' && c <= '\u2069')
                        || (Character.isISOControl(c) && c != '\t' && c != '\r' && c != '\n')) {
                    return null;
                }
            }
            if (extension.equals("py") && (text.contains("__id__") || text.contains("BasePlugin") || text.contains("__min_version__"))) {
                return null;
            }
            return excerpt(text);
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }

    private static String excerpt(String text) {
        StringBuilder out = new StringBuilder();
        int offset = text.startsWith("\ufeff") ? 1 : 0;
        int lines = 1;
        int count = 0;
        while (offset < text.length() && count < MAX_CHARS) {
            int cp = text.codePointAt(offset);
            offset += Character.charCount(cp);
            if (cp == '\r') {
                if (offset < text.length() && text.charAt(offset) == '\n') {
                    offset++;
                }
                cp = '\n';
            }
            if (cp == '\n' && ++lines > MAX_LINES) {
                break;
            }
            if (cp == '\t') {
                out.append("    ");
                count += 4;
            } else {
                out.appendCodePoint(cp);
                count++;
            }
        }
        while (out.length() > 0 && Character.isWhitespace(out.charAt(out.length() - 1))) {
            out.setLength(out.length() - 1);
        }
        if (out.length() == 0) return null;
        if (offset < text.length()) out.append('…');
        return out.toString();
    }
}
