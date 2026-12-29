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

    public String primaryCjk() {
        if (!ja.isEmpty()) return ja;
        if (!zh.isEmpty()) return zh;
        return ko;
    }

    public String primaryDisplay() {
        final String cjk = primaryCjk();
        return !cjk.isEmpty() ? cjk : en;
    }

    /**
     * Clean baseline bilingual string injected into MTR 3 (`cjk|en`), safe for all unmodified packs.
     * Supports any subset of ja/en/zh/ko (does not require Japanese).
     */
    public String toMtrBilingual() {
        final String cjk = primaryCjk();
        if (!cjk.isEmpty() && !en.isEmpty()) {
            return cjk + "|" + en;
        }
        if (!cjk.isEmpty()) {
            return cjk;
        }
        return en;
    }

    /**
     * Combines line names and service/type names into a clean MTR route name
     * (e.g. "江東線 各駅停車|Koto Line Local"), supporting any subset of the 4 languages.
     */
    public static String combineForMtr(LocalizedNames lineNames, LocalizedNames serviceNames) {
        final LocalizedNames ln = lineNames == null ? EMPTY : lineNames;
        final LocalizedNames sv = serviceNames == null ? EMPTY : serviceNames;
        final String cjk = joinNonEmpty(ln.primaryCjk(), sv.primaryCjk());
        final String eng = joinNonEmpty(ln.en, sv.en);
        if (!cjk.isEmpty() && !eng.isEmpty()) {
            return cjk + "|" + eng;
        }
        return !cjk.isEmpty() ? cjk : eng;
    }

    private static String joinNonEmpty(String a, String b) {
        if (a == null || a.isEmpty()) return b == null ? "" : b;
        if (b == null || b.isEmpty()) return a;
        return a + " " + b;
    }

    /**
     * Best-effort fallback lookup by language index: 0=ja, 1=en, 2=zh, 3=ko.
     */
    public String forLang(int langIndex) {
        return switch (langIndex) {
            case 1 -> !en.isEmpty() ? en : primaryCjk();
            case 2 -> !zh.isEmpty() ? zh : (!ja.isEmpty() ? ja : (!en.isEmpty() ? en : ko));
            case 3 -> !ko.isEmpty() ? ko : (!en.isEmpty() ? en : (!ja.isEmpty() ? ja : zh));
            default -> !ja.isEmpty() ? ja : (!zh.isEmpty() ? zh : (!ko.isEmpty() ? ko : en));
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
