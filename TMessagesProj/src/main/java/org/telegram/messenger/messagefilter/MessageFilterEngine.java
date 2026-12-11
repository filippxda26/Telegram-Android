package org.telegram.messenger.messagefilter;

import com.google.re2j.Matcher;
import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;

import java.text.Normalizer;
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
