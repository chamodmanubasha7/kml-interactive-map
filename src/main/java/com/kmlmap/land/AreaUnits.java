package com.kmlmap.land;

/** Conversions from square metres, with the exact definitions of the international units. */
public final class AreaUnits {

    private static final double SQUARE_METRES_PER_ACRE = 4046.8564224;
    private static final double SQUARE_METRES_PER_SQUARE_FOOT = 0.09290304;

    private AreaUnits() {
    }

    public static double hectares(double m2) {
        return m2 / 10_000;
    }

    public static double squareKilometres(double m2) {
        return m2 / 1_000_000;
    }

    public static double acres(double m2) {
        return m2 / SQUARE_METRES_PER_ACRE;
    }

    public static double squareFeet(double m2) {
        return m2 / SQUARE_METRES_PER_SQUARE_FOOT;
    }

    /** 1/160 acre, the usual unit for plots in Sri Lanka. */
    public static double perches(double m2) {
        return acres(m2) * 160;
    }
}
