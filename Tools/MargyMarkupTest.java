package com.exteragram.messenger.maw;

public final class MargyMarkupTest {
    public static void main(String[] args) {
        MargyMarkup.Guard allow = (s, e) -> false;
        String source = "⛄ [rainbow][big]😀[/big][/rainbow] ok";
        var result = MargyMarkup.encode(source, allow);
        assert result.text.equals("⛄ \u2060\u2064\u2062\u2062\u2062\u2062\u2060\u2062\u2062\u2062\u2062\u2063😀\u2061\u2061 ok");
        assert result.offsets[source.indexOf("ok")] == result.text.indexOf("ok");
        assert result.offsets[source.length()] == result.text.length();
        var runs = MargyMarkup.decode(result.text);
        assert runs.size() == 2 && runs.get(1).kind == 2;
        var big = runs.get(0);
        assert big.kind == 0 && big.value == 9;
        assert result.text.substring(big.start, big.end).equals("😀");
        for (String s : new String[] {"[big]x", "[dim][/dim]", "[size=14]x[/size]",
                "[dim][big]x[/dim][/big]", "[small][big]x[/big][/small]", "[dim]x[/big]"}) {
            assert MargyMarkup.encode(s, allow) == null;
        }
        assert MargyMarkup.encode("[dim]x[/dim]", (s, e) -> true) == null;
        var gradient = MargyMarkup.encode("[gradient]Цвет[/gradient][rainbow]🌈[/rainbow]", allow);
        var colors = MargyMarkup.decode(gradient.text);
        assert colors.size() == 2 && colors.get(0).kind == 2 && colors.get(0).value == MargyMarkup.GRADIENT;
        assert colors.get(1).kind == 2 && colors.get(1).value == 0;
        assert MargyMarkup.encode("[gradient][rainbow]x[/rainbow][/gradient]", allow) == null;
        assert MargyMarkup.decode(result.text.substring(0, result.text.lastIndexOf('\u2061'))) == null;
        assert MargyMarkup.decode("\u2060\u2062\u2063\u2062\u2062\u2062\u2064") == null;
        for (int n = 0; n < 14; n++) {
            String input = "[size=" + n + "]текст[/size]";
            assert MargyMarkup.decode(MargyMarkup.encode(input, allow).text).get(0).value == n;
        }
        for (int n = 0; n <= 201; n++) {
            var size = MargyMarkup.encode("[rainbow][size=" + n + "%]🙂[/size][/rainbow]", allow);
            if (n < 1 || n > 200) {
                assert size == null;
                continue;
            }
            var run = MargyMarkup.decode(size.text).get(0);
            assert run.percent == n && run.value == MargyMarkup.nearest(n);
            assert size.text.substring(run.start, run.end).equals("🙂");
        }
        String payload = "😀 [button=https://example.org/путь]Кнопка[/button][emoji=123]🙂[/emoji] [dim=3]a[/dim]";
        var encoded = MargyMarkup.encode(payload, allow);
        var decoded = MargyMarkup.decode(encoded.text);
        assert decoded.size() == 3;
        var button = decoded.get(0);
        assert button.kind == 3 && button.payload.equals("https://example.org/путь");
        assert button.start == 3 + 6 + 5 + 6 * button.payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        assert encoded.text.substring(button.start, button.end).equals("Кнопка");
        assert decoded.get(1).kind == 4 && decoded.get(1).payload.equals("123");
        assert decoded.get(1).start == encoded.offsets[payload.indexOf("🙂")];
        assert decoded.get(2).kind == 1 && decoded.get(2).value == 3;
        assert MargyMarkup.decode(MargyMarkup.encode("[button=@sample]a[/button]", allow).text)
                .get(0).payload.equals("https://t.me/sample");
        assert MargyMarkup.encode("[button=https://example.org/" + "a".repeat(225) + "]a[/button]", allow) == null;
        for (String url : new String[]{"file:///tmp/test", "intent://whatever", "https://user@example.org",
                "https://example.org/\u202eabc", "javascript:alert(1)", "data:text/html,bad", "tg://resolve"}) {
            assert !MargyMarkup.validLink(url);
            assert MargyMarkup.encode("[button=" + url + "]x[/button]", allow) == null;
        }
        for (String id : new String[]{"-1", "0", "0.1", "9223372036854775808", "text"}) {
            assert !MargyMarkup.validDocument(id);
            assert MargyMarkup.encode("[emoji=" + id + "]🙂[/emoji]", allow) == null;
        }
        System.out.println("MargyGram wire format, UTF-16 offsets, UTF-8 payloads, nesting, URLs and emoji IDs passed.");
    }
}
