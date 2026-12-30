package com.stationdata.api;

import com.stationdata.data.StationNumbering;

/** Immutable read-only view of one raw atomic station Numbering entry (prefix + number). */
public final class NumberingView {
    public final String lineId;
    public final String prefix;
    public final String number;
    public final String shape;
    public final String ringColor;
    public final String bgColor;
    public final String textColor;

    public NumberingView(StationNumbering src) {
        this.lineId = src.lineId;
        this.prefix = src.prefix;
        this.number = src.number;
        this.shape = src.shape;
        this.ringColor = src.ringColor;
        this.bgColor = src.bgColor;
        this.textColor = src.textColor;
    }

    public String lineId() { return lineId; }
    public String prefix() { return prefix; }
    public String number() { return number; }
    public String shape() { return shape; }
    public String ringColor() { return ringColor; }
    public String bgColor() { return bgColor; }
    public String textColor() { return textColor; }
}
