package org.telegram.messenger.messagefilter;

import com.google.re2j.Matcher;
import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;

import java.text.Normalizer;
import java.text.BreakIterator;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;

public final class MessageFilterEngine {
    private static final int MAX_RULES = 100;
    private static final int MAX_RULE_LENGTH = 256;
    private static final int MAX_TEXT_LENGTH = 32768;

    private final List<Rule> rules;
    private final List<Rule> exceptions;

    public MessageFilterEngine(String rules, String exceptions) {
        this.rules = compile(rules);
        this.exceptions = compile(exceptions);
    }

    public boolean matches(CharSequence text) {
        if (rules.isEmpty() || text == null || text.length() == 0 || text.length() > MAX_TEXT_LENGTH) {
            return false;
        }
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFC);
        if (matchesExceptionNormalized(normalized)) {
            return false;
        }
        for (Rule rule : rules) {
            if (rule.matches(normalized)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Return a local display projection, never changing the underlying message.
     * Whole-message exceptions retain precedence. If a rule only matches across
     * sentence boundaries, keep the existing conservative whole-message hide.
     */
    public String visibleText(String text) {
        if (text == null || !matches(text)) {
            return text;
        }
        StringBuilder visible = new StringBuilder();
        boolean removed = false;
        BreakIterator sentences = BreakIterator.getSentenceInstance(Locale.ROOT);
        for (String line : text.split("\\r\\n|\\r|\\n", -1)) {
            sentences.setText(line);
            StringBuilder visibleLine = new StringBuilder();
            int start = sentences.first();
            for (int end = sentences.next(); end != BreakIterator.DONE; start = end, end = sentences.next()) {
                // A greeting followed by emoji often has no sentence punctuation.
                for (String part : splitEmojiBoundaries(line.substring(start, end))) {
                    String segment = part.trim();
                    if (segment.isEmpty()) continue;
                    if (matches(segment)) {
                        removed = true;
                        segment = visibleClauses(segment);
                    }
                    if (!segment.isEmpty()) {
                        if (visibleLine.length() > 0) visibleLine.append(' ');
                        visibleLine.append(segment);
                    }
                }
            }
            if (visibleLine.length() > 0) {
                if (visible.length() > 0) visible.append('\n');
                visible.append(visibleLine);
            }
        }
        String result = visible.toString();
        return removed && !matches(result) ? result : "";
    }

    // A comma followed by an adversative conjunction can introduce unrelated
    // practical information in the same sentence. Do not split ordinary commas.
    private static final java.util.regex.Pattern CLAUSE_BOUNDARY =
            java.util.regex.Pattern.compile(",[\\t ]*(?=(?:но|а|однако|зато|but|however|yet)(?:[\\t ]|$))",
                    java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    private String visibleClauses(String sentence) {
        java.util.regex.Matcher boundary = CLAUSE_BOUNDARY.matcher(sentence);
        StringBuilder visible = new StringBuilder();
        int start = 0;
        int previousEnd = 0;
        boolean previousKept = false;
        boolean removed = false;
        while (true) {
            boolean hasBoundary = boundary.find();
            int end = hasBoundary ? boundary.start() : sentence.length();
            String clause = sentence.substring(start, end).trim();
            boolean keep = !clause.isEmpty() && !matches(clause);
            if (keep) {
                if (visible.length() > 0) {
                    if (previousKept) {
                        visible.append(sentence, previousEnd, start);
                    } else {
                        visible.append(' ');
                    }
                }
                if (visible.length() == 0 && removed) {
                    // A conjunction at the start of the remaining sentence becomes
                    // a new sentence start. Preserve all following code points.
                    int first = clause.codePointAt(0);
                    visible.appendCodePoint(Character.toTitleCase(first));
                    visible.append(clause, Character.charCount(first), clause.length());
                } else {
                    visible.append(clause);
                }
            } else if (!clause.isEmpty()) {
                removed = true;
            }
            previousKept = keep;
            previousEnd = end;
            if (!hasBoundary) break;
            start = boundary.end();
        }
        // Rules that match only across clause boundaries must not be bypassed.
        String result = visible.toString();
        return removed && !matches(result) ? result : "";
    }

    // A conservative informal-chat boundary: an emoji/symbol at the end of
    // a phrase, horizontal whitespace, then a new capitalized phrase.
    private static List<String> splitEmojiBoundaries(String sentence) {
        List<String> parts = new ArrayList<>();
        int partStart = 0;
        for (int i = 0; i < sentence.length();) {
            int cp = sentence.codePointAt(i);
            int next = i + Character.charCount(cp);
            if ((cp == ' ' || cp == '\t') && i > partStart) {
                int previous = sentence.codePointBefore(i);
                int type = Character.getType(previous);
                while (next < sentence.length()
                        && (sentence.charAt(next) == ' ' || sentence.charAt(next) == '\t')) {
                    next++;
                }
                if ((previous == 0xFE0F || type == Character.OTHER_SYMBOL
                        || type == Character.MODIFIER_SYMBOL) && next < sentence.length()
                        && Character.isUpperCase(sentence.codePointAt(next))) {
                    parts.add(sentence.substring(partStart, i));
                    partStart = next;
                }
            }
            i = next;
        }
        parts.add(sentence.substring(partStart));
        return parts;
    }

    public boolean matchesException(CharSequence text) {
        return text != null && text.length() > 0 && text.length() <= MAX_TEXT_LENGTH
                && matchesExceptionNormalized(Normalizer.normalize(text, Normalizer.Form.NFC));
    }

    private boolean matchesExceptionNormalized(String normalized) {
        for (Rule exception : exceptions) {
            if (exception.matches(normalized)) {
                return true;
            }
        }
        return false;
    }

    private static List<Rule> compile(String value) {
        List<Rule> result = new ArrayList<>();
        for (String line : value.split("\\r?\\n")) {
            String rule = line.trim();
            if (rule.isEmpty()) {
                continue;
            }
            if (result.size() == MAX_RULES || rule.length() > MAX_RULE_LENGTH || rule.equals("~")) {
                throw new IllegalArgumentException("Invalid filter rule length or count");
            }
            final boolean regex = rule.startsWith("~");
            String expression = Normalizer.normalize(regex ? rule.substring(1) : rule, Normalizer.Form.NFC);
            try {
                result.add(new Rule(Pattern.compile(regex ? expression : Pattern.quote(expression),
                        Pattern.CASE_INSENSITIVE), !regex));
            } catch (PatternSyntaxException exception) {
                throw new IllegalArgumentException("Invalid regular expression", exception);
            }
        }
        return result;
    }

    private static final class Rule {
        private final Pattern pattern;
        private final boolean wholeWord;

        private Rule(Pattern pattern, boolean wholeWord) {
            this.pattern = pattern;
            this.wholeWord = wholeWord;
        }

        private boolean matches(String text) {
            Matcher matcher = pattern.matcher(text);
            int offset = 0;
            while (offset <= text.length() && matcher.find(offset)) {
                int start = matcher.start();
                int end = matcher.end();
                if (!wholeWord || (start == 0 || !wordCharacter(text.codePointBefore(start))) &&
                        (end == text.length() || !wordCharacter(text.codePointAt(end)))) {
                    return true;
                }
                offset = start + Character.charCount(text.codePointAt(start));
            }
            return false;
        }

        private static boolean wordCharacter(int codePoint) {
            int type = Character.getType(codePoint);
            return Character.isLetterOrDigit(codePoint) || type == Character.CONNECTOR_PUNCTUATION ||
                    type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK ||
                    type == Character.ENCLOSING_MARK;
        }
    }
}
