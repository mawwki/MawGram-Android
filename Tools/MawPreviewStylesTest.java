package com.exteragram.messenger.maw;

import java.util.ArrayList;
import java.util.Arrays;

/** Plain JVM checks for static styles over already-validated local excerpts. */
public final class MawPreviewStylesTest {
    private static int checks;

    private static void expect(String extension, String text, String... expected) {
        ArrayList<String> spans = new ArrayList<>();
        MawPreviewStyles.apply(text, extension, (kind, start, end) ->
                spans.add(kind + " " + text.substring(start, end)));
        if (!spans.equals(Arrays.asList(expected))) {
            throw new AssertionError(extension + " " + text + " produced " + spans);
        }
        checks++;
    }

    public static void main(String[] args) {
        expect("md", "# Заголовок\n😀 **жирный** *курсив* и _ещё_",
                "BOLD Заголовок", "BOLD жирный", "ITALIC курсив", "ITALIC ещё");
        expect("markdown", "__strong__ `**raw**`", "BOLD strong", "CODE **raw**");
        expect("md", "snake_case_name 2 * 3 * 4 \\*escaped* **unfinished…");
        expect("md", "[example](file:///test) <img src='example'>");
        expect("md", "```py\n**raw**\n```\n*ok*", "CODE **raw**", "ITALIC ok");
        expect("md", "~~~\n*raw*…", "CODE *raw*…");
        expect("txt", "return 2; # **plain**");
        expect("log", "throw 'bad' // log");
        expect("java", "int x = 42; // return 1", "KEYWORD int", "NUMBER 42", "COMMENT // return 1");
        expect("py", "def example():\n    return '# hi' # 42",
                "KEYWORD def", "KEYWORD return", "STRING '# hi'", "COMMENT # 42");
        expect("js", "const a = \"\\\"//\"; /* 12\n34 */",
                "KEYWORD const", "STRING \"\\\"//\"", "COMMENT /* 12\n34 */");
        expect("json", "{\"key\": [true, 3.14, null]}", "STRING \"key\"", "KEYWORD true", "NUMBER 3.14", "KEYWORD null");
        expect("sql", "SELECT x FROM t -- 42", "KEYWORD SELECT", "KEYWORD FROM", "COMMENT -- 42");
        expect("kt", "val returned = 1", "KEYWORD val", "NUMBER 1");
        expect("md", "*".repeat(640));
        System.out.println(checks + " MawPreviewStyles checks passed");
    }
}
