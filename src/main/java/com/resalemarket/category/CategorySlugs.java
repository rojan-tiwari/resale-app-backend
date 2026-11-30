package com.resalemarket.category;

import java.text.Normalizer;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * The address-friendly name of a category ({@code mobiles-tablets}), made from its name. Accents are folded away, anything that is not
 * a letter or digit becomes a hyphen, and a name with no Latin letters at all (Nepali, for instance) falls back to {@code category};
 * a number is added until the slug is free. An administrator can always give an address of their own.
 */
final class CategorySlugs {

    static final int MAX_LENGTH = 120;
    private static final String FALLBACK = "category";

    private CategorySlugs() {
    }

    static String slugify(String name) {
        String folded = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        String slug = folded.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (slug.length() > MAX_LENGTH - 6) {
            slug = slug.substring(0, MAX_LENGTH - 6).replaceAll("-+$", "");
        }
        return slug.isEmpty() ? FALLBACK : slug;
    }

    /** The slug of {@code name}, or the first of {@code slug-2}, {@code slug-3}, ... that {@code taken} does not report as used. */
    static String unique(String name, Predicate<String> taken) {
        String base = slugify(name);
        String candidate = base;
        for (int n = 2; taken.test(candidate); n++) {
            candidate = base + "-" + n;
        }
        return candidate;
    }
}
