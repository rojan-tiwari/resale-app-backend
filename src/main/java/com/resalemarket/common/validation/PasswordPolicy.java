package com.resalemarket.common.validation;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * What a new password must satisfy: at least {@value #MIN_LENGTH} characters, nothing that is a well-known password or a
 * trivial pattern, and nothing built from the person's own e-mail address or name. The rules follow NIST SP 800-63B and
 * OWASP ASVS 2.1: length first, no composition rules ("one capital, one digit") that only push people to {@code Password1!}.
 *
 * <p>Pure and stateless, so it is used both by the request validation ({@link StrongPassword}) and by the services that know
 * more about the person (their e-mail address and name). Applies to <em>new</em> passwords only; an existing, shorter password
 * still signs in until its owner changes it.
 */
public final class PasswordPolicy {

    /** Counted in characters (code points), not bytes: a Nepali password is as long as it looks. */
    public static final int MIN_LENGTH = 12;

    /** BCrypt reads the first 72 bytes only, so a longer password would be silently cut; the request validation refuses it. */
    public static final int MAX_BYTES = 72;

    static final String TOO_SHORT = "must be at least " + MIN_LENGTH + " characters";
    static final String TOO_COMMON = "is too common or too easy to guess; choose a longer phrase of your own";
    static final String PERSONAL = "must not contain your name or e-mail address";

    private static final String BLOCKLIST = "/common-passwords.txt";
    private static final Set<String> COMMON = load();

    /** Look-alikes that people use to dress up a word: {@code p@ssw0rd}. */
    private static final String LOOK_ALIKE_FROM = "@4$5!1|0378+";
    private static final String LOOK_ALIKE_TO = "aassiiloetbt";

    /** The keyboard read row by row, the digits as a ring (so 123456789012 and 987654321098 are runs) and the alphabet. */
    private static final String[] KEYBOARD_ROWS = {"qwertyuiopasdfghjklzxcvbnm", "12345678901234567890", "abcdefghijklmnopqrstuvwxyz"};

    private PasswordPolicy() {
    }

    /**
     * The first rule the password breaks, as the end of the sentence "The password ...", or empty when it is acceptable.
     *
     * @param personalWords the person's e-mail address, display name and the like; any part of at least four letters that the
     *                      password contains is refused. Pass an empty collection when nothing is known about the person.
     */
    public static Optional<String> violation(String password, Collection<String> personalWords) {
        if (password == null || password.codePointCount(0, password.length()) < MIN_LENGTH) {
            return Optional.of(TOO_SHORT);
        }
        if (isCommon(password)) {
            return Optional.of(TOO_COMMON);
        }
        String letters = lettersOnly(unDisguise(password));
        for (String word : personalWords) {
            for (String part : parts(word)) {
                if (part.length() >= 4 && letters.contains(part)) {
                    return Optional.of(PERSONAL);
                }
            }
        }
        return Optional.empty();
    }

    /** True for a well-known password, a repeated unit ({@code abcabcabcabc}), or a run along the keyboard or the alphabet. */
    static boolean isCommon(String password) {
        String lower = password.toLowerCase(Locale.ROOT);
        for (String candidate : candidates(lower)) {
            if (COMMON.contains(candidate)) {
                return true;
            }
        }
        return isRepetition(lower) || isRun(lower);
    }

    /**
     * The spellings a well-known word can hide behind: as typed, with its look-alikes undone, and each of those with the digits and
     * symbols stuck to its ends removed. The ends are removed <em>before</em> the look-alikes are undone, because a trailing "2026!"
     * would otherwise turn into letters and no longer be recognised as decoration.
     */
    private static Set<String> candidates(String lower) {
        Set<String> found = new HashSet<>();
        String trimmed = withoutLeadingNonLetters(withoutTrailingNonLetters(lower));
        for (String base : new String[] {lower, withoutTrailingNonLetters(lower), trimmed}) {
            found.add(base);
            found.add(unDisguise(base));
        }
        found.add(withoutTrailingNonLetters(unDisguise(lower)));
        return found;
    }

    private static boolean isRepetition(String value) {
        int[] points = value.codePoints().toArray();
        for (int unit = 1; unit <= points.length / 3 && unit <= 6; unit++) {
            boolean repeats = true;
            for (int i = unit; i < points.length && repeats; i++) {
                repeats = points[i] == points[i - unit];
            }
            if (repeats) {
                return true;
            }
        }
        return false;
    }

    /** Characters that follow each other on a keyboard row or in the alphabet, up or down, for the whole password. */
    private static boolean isRun(String value) {
        for (String row : KEYBOARD_ROWS) {
            if (row.contains(value) || new StringBuilder(row).reverse().toString().contains(value)) {
                return true;
            }
        }
        int[] points = value.codePoints().toArray();
        int step = points.length > 1 ? points[1] - points[0] : 0;
        if (Math.abs(step) != 1) {
            return false;
        }
        for (int i = 1; i < points.length; i++) {
            if (points[i] - points[i - 1] != step) {
                return false;
            }
        }
        return true;
    }

    private static String unDisguise(String value) {
        StringBuilder out = new StringBuilder(value.length());
        value.codePoints().forEach(point -> {
            int at = point < 128 ? LOOK_ALIKE_FROM.indexOf(point) : -1;
            out.appendCodePoint(at >= 0 ? LOOK_ALIKE_TO.charAt(at) : point);
        });
        return out.toString();
    }

    private static String withoutTrailingNonLetters(String value) {
        int end = value.length();
        while (end > 0 && !Character.isLetter(value.codePointBefore(end))) {
            end -= Character.charCount(value.codePointBefore(end));
        }
        return value.substring(0, end);
    }

    private static String withoutLeadingNonLetters(String value) {
        int start = 0;
        while (start < value.length() && !Character.isLetter(value.codePointAt(start))) {
            start += Character.charCount(value.codePointAt(start));
        }
        return value.substring(start);
    }

    private static String lettersOnly(String value) {
        StringBuilder out = new StringBuilder(value.length());
        value.toLowerCase(Locale.ROOT).codePoints().filter(Character::isLetter).forEach(out::appendCodePoint);
        return out.toString();
    }

    /** The runs of letters of an e-mail address or a name: {@code sita.sharma@example.com} gives sita, sharma, example, com. */
    private static Set<String> parts(String word) {
        Set<String> found = new HashSet<>();
        if (word == null) {
            return found;
        }
        StringBuilder current = new StringBuilder();
        word.toLowerCase(Locale.ROOT).codePoints().forEach(point -> {
            if (Character.isLetter(point)) {
                current.appendCodePoint(point);
            } else if (!current.isEmpty()) {
                found.add(current.toString());
                current.setLength(0);
            }
        });
        if (!current.isEmpty()) {
            found.add(current.toString());
        }
        return found;
    }

    private static Set<String> load() {
        Set<String> words = new HashSet<>();
        try (InputStream stream = PasswordPolicy.class.getResourceAsStream(BLOCKLIST)) {
            if (stream == null) {
                throw new IllegalStateException("The password blocklist " + BLOCKLIST + " is missing from the class path.");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                String word = line.strip().toLowerCase(Locale.ROOT);
                if (!word.isEmpty() && !word.startsWith("#")) {
                    words.add(word);
                }
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return Set.copyOf(words);
    }
}
