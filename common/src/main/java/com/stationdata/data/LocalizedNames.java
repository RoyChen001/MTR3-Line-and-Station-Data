package com.stationdata.data;

import java.util.Objects;

/**
 * Immutable multilingual station/line names plus Japanese furigana (ruby).
 * All fields are trimmed non-null strings (empty string means unset).
 */
public final class LocalizedNames {
    public static final LocalizedNames EMPTY = new LocalizedNames("", "", "", "", "");

    public final String ja;
    public final String en;
    public final String zh;
    public final String ko;
    public final String ruby;

    public LocalizedNames(String ja, String en, String zh, String ko, String ruby) {
        this.ja = clean(ja);
        this.en = clean(en);
        this.zh = clean(zh);
        this.ko = clean(ko);
        this.ruby = clean(ruby);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    public boolean isEmpty() {
        return ja.isEmpty() && en.isEmpty() && zh.isEmpty() && ko.isEmpty() && ruby.isEmpty();
    }

    /**
     * Clean baseline bilingual string injected into MTR 3 (`ja|en`), safe for all unmodified packs.
     */
    public String toMtrBilingual() {
        if (!ja.isEmpty() && !en.isEmpty()) {
            return ja + "|" + en;
        }
        if (!ja.isEmpty()) {
            return ja;
        }
        if (!en.isEmpty()) {
            return en;
        }
        if (!zh.isEmpty()) {
            return zh;
        }
        return ko;
    }

    /**
     * Best-effort fallback lookup by language index: 0=ja, 1=en, 2=zh, 3=ko.
     */
    public String forLang(int langIndex) {
        return switch (langIndex) {
            case 1 -> !en.isEmpty() ? en : ja;
            case 2 -> !zh.isEmpty() ? zh : (!ja.isEmpty() ? ja : en);
            case 3 -> !ko.isEmpty() ? ko : (!en.isEmpty() ? en : ja);
            default -> !ja.isEmpty() ? ja : en;
        };
    }

    /**
     * Parses initial ja/en (and optional zh/ko) from an existing MTR station/route name.
     * Strips any `||...` extra segment so legacy markers do not pollute clean canonical names.
     */
    public static LocalizedNames parseFromMtr(String rawMtrName) {
        if (rawMtrName == null || rawMtrName.isBlank()) {
            return EMPTY;
        }
        String base = rawMtrName;
        final int doublePipe = base.indexOf("||");
        if (doublePipe >= 0) {
            base = base.substring(0, doublePipe);
        }
        final String[] parts = base.replace('\uFF5C', '|').split("\\|");
        String ja = "";
        String en = "";
        String zh = "";
        String ko = "";
        int pos = 0;
        for (String rawPart : parts) {
            final String p = rawPart.trim();
            if (p.isEmpty() || p.contains("=")) {
                continue;
            }
            if (pos == 0) {
                ja = p;
            } else if (pos == 1) {
                en = p;
            } else if (pos == 2) {
                zh = p;
            } else if (pos == 3) {
                ko = p;
            }
            pos++;
        }
        return new LocalizedNames(ja, en, zh, ko, "");
    }

    /**
     * Updates only ja/en when MTR station name changed externally, preserving user-filled zh/ko/ruby.
     */
    public LocalizedNames withMtrJaEn(String newJa, String newEn) {
        return new LocalizedNames(
                newJa != null ? newJa : this.ja,
                newEn != null ? newEn : this.en,
                this.zh,
                this.ko,
                this.ruby
        );
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LocalizedNames that)) return false;
        return ja.equals(that.ja) && en.equals(that.en) && zh.equals(that.zh)
                && ko.equals(that.ko) && ruby.equals(that.ruby);
    }

    @Override
    public int hashCode() {
        return Objects.hash(ja, en, zh, ko, ruby);
    }

    @Override
    public String toString() {
        return "LocalizedNames{ja='" + ja + "', en='" + en + "', zh='" + zh + "', ko='" + ko + "', ruby='" + ruby + "'}";
    }
}
