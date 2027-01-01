package com.trydent.launchertweaks;

import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.util.Patterns;

import com.google.mlkit.vision.text.Text;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The text of a picture, with the place of every character in picture pixels. */
final class TextMap {
    final String text;
    /** left, top, right, bottom per character. */
    private final int[] boxes;
    /** start, end (exclusive, without the separator after the line) per line. */
    private final int[] lines;

    private TextMap(String text, int[] boxes, int[] lines) {
        this.text = text;
        this.boxes = boxes;
        this.lines = lines;
    }

    static TextMap from(Text result) {
        StringBuilder out = new StringBuilder();
        List<Rect> places = new ArrayList<>();
        List<Integer> lines = new ArrayList<>();
        for (Text.TextBlock block : result.getTextBlocks()) {
            List<Text.Line> rows = block.getLines();
            for (int i = 0; i < rows.size(); i++) {
                Text.Line row = rows.get(i);
                int start = out.length();
                for (Text.Element word : row.getElements()) {
                    if (out.length() > start) add(out, places, " ", null);
                    for (Text.Symbol s : word.getSymbols()) add(out, places, s.getText(), s.getBoundingBox());
                }
                if (out.length() == start) continue;
                lines.add(start);
                lines.add(out.length());
                boolean wraps = i + 1 < rows.size() && wrapped(block, row, rows.get(i + 1));
                add(out, places, wraps ? " " : "\n", null);
            }
        }
        int[] boxes = new int[places.size() * 4];
        for (int i = 0; i < places.size(); i++) {
            Rect r = places.get(i);
            if (r == null) { // a gap: from the character before it to the one after it
                Rect before = i > 0 && places.get(i - 1) != null ? places.get(i - 1) : new Rect();
                Rect after = i + 1 < places.size() ? places.get(i + 1) : null;
                boolean sameLine = after != null && after.left >= before.right && after.top < before.bottom;
                r = new Rect(before.right, before.top, sameLine ? after.left : before.right, before.bottom);
            }
            boxes[i * 4] = r.left;
            boxes[i * 4 + 1] = r.top;
            boxes[i * 4 + 2] = r.right;
            boxes[i * 4 + 3] = r.bottom;
        }
        return new TextMap(out.toString(), boxes, lines.stream().mapToInt(Integer::intValue).toArray());
    }

    /** A line is wrapped (not ended) if the next line's first word would not have fit behind it. */
    private static boolean wrapped(Text.TextBlock block, Text.Line row, Text.Line next) {
        Rect all = block.getBoundingBox(), a = row.getBoundingBox();
        if (all == null || a == null || next.getElements().isEmpty()) return false;
        Rect word = next.getElements().get(0).getBoundingBox();
        return word != null && a.right + a.height() / 4 + word.width() > all.right;
    }

    private static void add(StringBuilder out, List<Rect> places, String s, Rect box) {
        out.append(s);
        for (int i = 0; i < s.length(); i++) {
            places.add(box == null ? null : new Rect(box.left + box.width() * i / s.length(), box.top,
                    box.left + box.width() * (i + 1) / s.length(), box.bottom));
        }
    }

    Bundle toBundle() {
        Bundle b = new Bundle();
        b.putString("text", text);
        b.putIntArray("boxes", boxes);
        b.putIntArray("lines", lines);
        return b;
    }

    static TextMap from(Bundle b) {
        return new TextMap(b.getString("text"), b.getIntArray("boxes"), b.getIntArray("lines"));
    }

    /** Several texts after each other, each moved to its place. */
    static TextMap join(List<TextMap> maps, List<Rect> places) {
        StringBuilder text = new StringBuilder();
        int chars = 0, rows = 0;
        for (TextMap m : maps) {
            chars += m.boxes.length;
            rows += m.lines.length;
        }
        int[] boxes = new int[chars], lines = new int[rows];
        int b = 0, l = 0;
        for (int i = 0; i < maps.size(); i++) {
            TextMap m = maps.get(i);
            Rect at = places.get(i);
            for (int v : m.lines) lines[l++] = v + text.length();
            for (int k = 0; k < m.boxes.length; k++) boxes[b++] = m.boxes[k] + (k % 2 == 0 ? at.left : at.top);
            text.append(m.text);
        }
        return new TextMap(text.toString(), boxes, lines);
    }

    boolean isEmpty() { return lines.length == 0; }

    int length() { return isEmpty() ? 0 : lines[lines.length - 1]; }

    private int lineCount() { return lines.length / 2; }

    private RectF lineBox(int line, int from, int to) {
        RectF r = new RectF(boxes[from * 4], boxes[from * 4 + 1], boxes[to * 4 - 2], boxes[to * 4 - 1]);
        for (int i = from; i < to; i++) {
            r.union(boxes[i * 4], boxes[i * 4 + 1], boxes[i * 4 + 2], boxes[i * 4 + 3]);
        }
        // Same height over the whole line, however little of it is meant.
        for (int i = lines[line * 2]; i < lines[line * 2 + 1]; i++) {
            r.top = Math.min(r.top, boxes[i * 4 + 1]);
            r.bottom = Math.max(r.bottom, boxes[i * 4 + 3]);
        }
        return r;
    }

    /** One box per line touched by the range. */
    List<RectF> boxes(int start, int end) {
        List<RectF> out = new ArrayList<>();
        for (int l = 0; l < lineCount(); l++) {
            int from = Math.max(start, lines[l * 2]), to = Math.min(end, lines[l * 2 + 1]);
            if (from < to) out.add(lineBox(l, from, to));
        }
        return out;
    }

    /** The character at this place, or -1 if it is more than slop away from any text. */
    int charAt(float x, float y, float slop) {
        int line = nearestLine(x, y, slop);
        if (line < 0) return -1;
        int last = lines[line * 2 + 1] - 1;
        for (int i = lines[line * 2]; i < last; i++) if (x < boxes[i * 4 + 2]) return i;
        return last;
    }

    /** The gap between characters nearest to this place. */
    int caretAt(float x, float y) {
        int line = nearestLine(x, y, Float.MAX_VALUE);
        for (int i = lines[line * 2]; i < lines[line * 2 + 1]; i++) {
            if (x < (boxes[i * 4] + boxes[i * 4 + 2]) / 2f) return i;
        }
        return lines[line * 2 + 1];
    }

    private int nearestLine(float x, float y, float slop) {
        int best = -1;
        float bestDistance = Float.MAX_VALUE;
        for (int l = 0; l < lineCount(); l++) {
            RectF r = lineBox(l, lines[l * 2], lines[l * 2 + 1]);
            float dx = Math.max(0, Math.max(r.left - x, x - r.right));
            float dy = Math.max(0, Math.max(r.top - y, y - r.bottom));
            if (dx > slop || dy > slop) continue;
            float d = dx + dy * 3; // beside a line counts as on it, sooner than above or below another
            if (d < bestDistance) {
                bestDistance = d;
                best = l;
            }
        }
        return best;
    }

    /** The word around a character; a whole web address, e-mail address or phone number counts as one word. */
    int[] wordAt(int at) {
        for (Pattern p : new Pattern[] {Patterns.EMAIL_ADDRESS, Patterns.WEB_URL, Patterns.PHONE}) {
            Matcher m = p.matcher(text);
            while (m.find() && m.start() <= at) {
                if (at < m.end() && m.end() - m.start() > 6) return new int[] {m.start(), m.end()};
            }
        }
        BreakIterator it = BreakIterator.getWordInstance();
        it.setText(text);
        int end = it.following(at);
        int start = it.previous();
        if (end == BreakIterator.DONE) end = text.length();
        return new int[] {start, Math.min(end, length())};
    }
}
