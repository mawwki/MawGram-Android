package com.exteragram.messenger.maw;

import org.telegram.tgnet.TLRPC;

/** Run on the JVM with the compiled Telegram and MawGram classes. */
public final class MawAutoQuoteTest {
    private static int checks;

    private static TLRPC.TL_message text(String text) {
        TLRPC.TL_message message = new TLRPC.TL_message();
        message.id = 18;
        message.message = text;
        return message;
    }

    private static void expect(TLRPC.Message message, int limit, int expected) {
        checks++;
        int actual = MawAutoQuote.prefixEnd(message, limit);
        if (actual != expected) {
            throw new AssertionError("Case " + checks + ": expected " + expected + ", got " + actual);
        }
    }

    private static TLRPC.MessageEntity span(TLRPC.MessageEntity entity, int offset, int length) {
        entity.offset = offset;
        entity.length = length;
        return entity;
    }

    public static void main(String[] args) {
        expect(text("Привет"), 100, 6);
        expect(text("Привет"), 4, 4);
        expect(text("т".repeat(1100)), 4096, 1024);
        expect(text("Привет"), 0, 0);
        expect(text(null), 42, 0);
        expect(text(""), 42, 0);
        expect(text(" \n\t  hello"), 5, 0);
        expect(text("ab😀z"), 3, 2);
        expect(text("ab😀z"), 4, 4);
        expect(text("abи\u0306z"), 3, 2);
        for (String emoji : new String[]{"👩🏽", "👨‍👨‍👦", "👩🏽‍🚀"}) {
            for (int split = 1; split < emoji.length(); split++) {
                expect(text("ab" + emoji + "cd"), 2 + split, 2);
            }
            expect(text("ab" + emoji + "cd"), 2 + emoji.length(), 2 + emoji.length());
        }
        TLRPC.TL_message styled = text("abcdefgh");
        styled.entities.add(span(new TLRPC.TL_messageEntityBold(), 0, 8));
        expect(styled, 5, 5);
        styled.entities.add(span(new TLRPC.TL_messageEntityCustomEmoji(), 3, 4));
        expect(styled, 5, 3);
        expect(styled, 7, 7);
        styled.entities.add(span(new TLRPC.TL_messageEntitySpoiler(), 6, 2));
        expect(styled, 4, 0);
        TLRPC.TL_message withLink = text("abc.org");
        withLink.entities.add(span(new TLRPC.TL_messageEntityUrl(), 0, 7));
        expect(withLink, 5, 0);
        expect(withLink, 7, 7);
        withLink.entities.add(span(new TLRPC.TL_messageEntityItalic(), 0, Integer.MAX_VALUE));
        expect(withLink, 7, 0);
        TLRPC.TL_message malformed = text("😀abc");
        malformed.entities.add(span(new TLRPC.TL_messageEntityCustomEmoji(), 0, 1));
        expect(malformed, 7, 0);
        malformed.entities.clear();
        malformed.entities.add(span(new TLRPC.TL_messageEntityBold(), 1, 4));
        expect(malformed, 7, 0);
        TLRPC.TL_message media = text("caption");
        media.media = new TLRPC.TL_messageMediaPhoto();
        expect(media, 128, 7);
        media.media.ttl_seconds = 10;
        expect(media, 128, 0);
        media.media.ttl_seconds = 0;
        media.media.spoiler = true;
        expect(media, 128, 0);
        media.media = new TLRPC.TL_messageMediaPoll();
        expect(media, 128, 0);
        TLRPC.TL_message protectedText = text("protected");
        protectedText.noforwards = true;
        expect(protectedText, 64, 0);
        protectedText.noforwards = false;
        protectedText.ttl_period = 86400;
        expect(protectedText, 64, 0);
        protectedText.ttl_period = 0;
        protectedText.id = -1;
        expect(protectedText, 64, 0);
        TLRPC.TL_message_secret secret = new TLRPC.TL_message_secret();
        secret.id = 7;
        secret.message = "text";
        expect(secret, 64, 0);
        System.out.println(checks + " MawAutoQuote checks passed");
        assert MawAutoQuote.plainText(text("Привет мир")).equals("Привет мир");
        assert MawAutoQuote.plainText(text("x".repeat(4096))).length() == 4096;
        assert MawAutoQuote.plainText(text("x".repeat(4097))) == null;
        assert MawAutoQuote.plainText(text("  ")) == null;
        assert MawAutoQuote.plainText(secret) == null;
        assert MawAutoQuote.plainText(styled) == null;
        assert MawAutoQuote.plainText(withLink) == null;
        assert MawAutoQuote.plainText(media) == null;
        assert MawAutoQuote.plainText(protectedText) == null;
        TLRPC.TL_message copy = text("copy");
        copy.noforwards = true;
        assert MawAutoQuote.plainText(copy) == null;
        copy.noforwards = false;
        copy.ttl_period = 20;
        assert MawAutoQuote.plainText(copy) == null;
        copy.ttl_period = 0;
        copy.media = new TLRPC.TL_messageMediaPhoto();
        assert MawAutoQuote.plainText(copy) == null;
        copy.media = null;
        copy.fwd_from = new TLRPC.TL_messageFwdHeader();
        assert MawAutoQuote.plainText(copy) == null;
        copy.fwd_from = null;
        copy.entities.add(span(new TLRPC.TL_messageEntityTextUrl(), 0, 3));
        assert MawAutoQuote.plainText(copy) == null;
        System.out.println("14 plain text transfer checks passed");
    }
}
