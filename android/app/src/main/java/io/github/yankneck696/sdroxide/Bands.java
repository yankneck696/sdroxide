package io.github.yankneck696.sdroxide;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The bands the Band button offers. TCI carries no band plan, so the list is kept here. Bands,
 * edges and opening frequencies follow SDRoxide Brown's tables (band.rs, broadcast.rs, cb.rs and
 * its Radio Classic groups); an edge that differs by region is given at its widest.
 *
 * <p>These are places to go, not permission to transmit: SDRoxide decides that. No Android in here.
 */
final class Bands {
    static final class Band {
        /** What its saved place is filed under: never change one. */
        final String key;
        final String group;
        final String label;
        final double low;
        final double high;
        final double start;
        final String mode;

        private Band(String group, String label, double lowMhz, double highMhz, double startMhz,
                String mode) {
            this.key = group + "/" + label;
            this.group = group;
            this.label = label;
            this.low = hz(lowMhz);
            this.high = hz(highMhz);
            this.start = hz(startMhz);
            this.mode = mode;
        }

        boolean holds(double hz) {
            return hz >= low && hz <= high;
        }

        /** A single channel has nowhere else to remember. */
        boolean isChannel() {
            return high - low <= 5000;
        }

        /** Its name away from its group's heading, where 60 m alone could be either of two. */
        String fullName() {
            return group.equals(SHORTWAVE) ? label + " SW" : group.equals(MARINE) ? "Marine " + label
                    : label;
        }
    }

    static final String HAM = "Ham";
    static final String SHORTWAVE = "Shortwave broadcast (SWL)";
    static final String BROADCAST = "Longwave, medium wave and FM";
    static final String CB = "CB and license-free";
    static final String AIR = "Aircraft";
    static final String MARINE = "Marine";

    static final List<Band> ALL;

    static {
        List<Band> b = new ArrayList<>();
        // First, so that where a broadcast band lies inside a ham band the ham name wins.
        b.add(new Band(HAM, "160 m", 1.8, 2.0, 1.84, "lsb"));
        b.add(new Band(HAM, "80 m", 3.5, 4.0, 3.7, "lsb"));
        b.add(new Band(HAM, "60 m", 5.33, 5.407, 5.357, "usb"));
        b.add(new Band(HAM, "40 m", 7.0, 7.3, 7.1, "lsb"));
        b.add(new Band(HAM, "30 m", 10.1, 10.15, 10.12, "cw"));
        b.add(new Band(HAM, "20 m", 14.0, 14.35, 14.2, "usb"));
        b.add(new Band(HAM, "17 m", 18.068, 18.168, 18.12, "usb"));
        b.add(new Band(HAM, "15 m", 21.0, 21.45, 21.25, "usb"));
        b.add(new Band(HAM, "12 m", 24.89, 24.99, 24.94, "usb"));
        b.add(new Band(HAM, "10 m", 28.0, 29.7, 28.4, "usb"));
        b.add(new Band(HAM, "6 m", 50.0, 54.0, 50.15, "usb"));
        b.add(new Band(HAM, "4 m", 70.0, 70.5, 70.2, "usb"));
        b.add(new Band(HAM, "2 m", 144.0, 148.0, 145.5, "nfm"));
        b.add(new Band(HAM, "1.25 m", 220.0, 225.0, 223.5, "nfm"));
        // Brown opens 70 cm on a picture mode's frequency; this is the SSB calling frequency.
        b.add(new Band(HAM, "70 cm", 420.0, 450.0, 432.1, "usb"));
        b.add(new Band(HAM, "33 cm", 902.0, 928.0, 902.1, "usb"));
        b.add(new Band(HAM, "23 cm", 1240.0, 1300.0, 1296.2, "usb"));
        b.add(new Band(HAM, "13 cm", 2300.0, 2450.0, 2320.2, "usb"));
        b.add(new Band(HAM, "9 cm", 3300.0, 3500.0, 3400.1, "usb"));
        b.add(new Band(HAM, "5 cm", 5650.0, 5925.0, 5760.1, "usb"));
        b.add(new Band(HAM, "3 cm", 10000.0, 10500.0, 10368.1, "usb"));

        shortwave(b, "120 m", 2300, 2495);
        shortwave(b, "90 m", 3200, 3400);
        shortwave(b, "75 m", 3900, 4000);
        shortwave(b, "60 m", 4750, 5060);
        shortwave(b, "49 m", 5900, 6200);
        shortwave(b, "41 m", 7200, 7450);
        shortwave(b, "31 m", 9400, 9900);
        shortwave(b, "25 m", 11600, 12100);
        shortwave(b, "22 m", 13570, 13870);
        shortwave(b, "19 m", 15100, 15800);
        shortwave(b, "16 m", 17480, 17900);
        shortwave(b, "15 m", 18900, 19020);
        shortwave(b, "13 m", 21450, 21850);
        shortwave(b, "11 m", 25670, 26100);

        b.add(new Band(BROADCAST, "LW", 0.1485, 0.2835, 0.198, "am"));
        b.add(new Band(BROADCAST, "MW (AM)", 0.5265, 1.7, 1.0, "am"));
        b.add(new Band(BROADCAST, "FM", 87.5, 108.0, 100.0, "wfm"));
        b.add(new Band(BROADCAST, "FM 64–87", 64.0, 87.5, 76.0, "wfm"));

        channel(b, CB, "CB ch 9", 27.065, "am");
        channel(b, CB, "CB ch 19", 27.185, "am");
        b.add(new Band(CB, "11 m CB", 26.965, 27.86, 27.245, "usb"));
        channel(b, CB, "UK ch 19", 27.78125, "nfm");
        b.add(new Band(CB, "PMR446", 446.0, 446.2, 446.09375, "nfm"));
        b.add(new Band(CB, "868 MHz", 863.0, 870.0, 869.525, "nfm"));

        b.add(new Band(AIR, "Civil", 108.1, 137.0, 121.5, "am"));
        b.add(new Band(AIR, "Military", 225.1, 400.0, 243.0, "am"));

        channel(b, MARINE, "Ch 16", 156.8, "nfm");
        channel(b, MARINE, "Ch 9", 156.45, "nfm");
        channel(b, MARINE, "Ch 6", 156.3, "nfm");
        channel(b, MARINE, "Ch 12", 156.6, "nfm");
        channel(b, MARINE, "Ch 13", 156.65, "nfm");
        channel(b, MARINE, "Ch 14", 156.7, "nfm");
        channel(b, MARINE, "Ch 70 DSC", 156.525, "nfm");
        channel(b, MARINE, "2182 kHz", 2.182, "usb");
        ALL = Collections.unmodifiableList(b);
    }

    private Bands() {}

    private static double hz(double mhz) {
        return Math.round(mhz * 1e6);
    }

    private static void shortwave(List<Band> b, String label, double lowKhz, double highKhz) {
        double middle = Math.round((lowKhz + highKhz) / 2 / 5) * 5;
        b.add(new Band(SHORTWAVE, label, lowKhz / 1000, highKhz / 1000, middle / 1000, "am"));
    }

    private static void channel(List<Band> b, String group, String label, double mhz, String mode) {
        b.add(new Band(group, label, mhz - 0.0025, mhz + 0.0025, mhz, mode));
    }

    /** The band the dial is in: the one last chosen if it still fits, or the first that does. */
    static Band at(double hz, String chosenKey) {
        Band first = null;
        for (Band b : ALL) {
            if (!b.holds(hz)) continue;
            if (b.key.equals(chosenKey)) return b;
            if (first == null) first = b;
        }
        return first;
    }
}
