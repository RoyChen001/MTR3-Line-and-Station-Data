package com.stationdata.api;

import com.stationdata.data.StationNumbering;

/** Immutable read-only view of one station Numbering (e.g. "JY-20", "F-16"). */
public final class NumberingView {
    public final String lineKey;
    public final String numbering;
    public final String prefix;
    public final String number;
    public final String compact;
    public final String shape;
    public final String ringColor;
    public final String bgColor;
    public final String textColor;

    public NumberingView(StationNumbering src) {
        this.lineKey = src.lineKey;
        this.numbering = src.numbering;
        this.prefix = src.prefix();
        this.number = src.number();
        this.compact = src.compact();
        this.shape = src.shape;
        this.ringColor = src.ringColor;
        this.bgColor = src.bgColor;
        this.textColor = src.textColor;
    }

    public String lineKey() { return lineKey; }
    public String numbering() { return numbering; }
    public String prefix() { return prefix; }
    public String number() { return number; }
    public String compact() { return compact; }
    public String shape() { return shape; }
    public String ringColor() { return ringColor; }
    public String bgColor() { return bgColor; }
    public String textColor() { return textColor; }
}
