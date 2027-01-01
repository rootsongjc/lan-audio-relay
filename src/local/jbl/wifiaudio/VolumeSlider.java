package local.jbl.wifiaudio;

final class VolumeSlider {
    static final class Range {
        final int minimum;
        final int maximum;
        final int step;

        private Range(int minimum, int maximum, int step) {
            this.minimum = minimum;
            this.maximum = maximum;
            this.step = step;
        }

        static Range verified(int minimum, int maximum, int step) {
            if (minimum < 0 || maximum > 65535 || maximum <= minimum || step <= 0 || step > maximum - minimum) {
                return null;
            }
            return new Range(minimum, maximum, step);
        }

        int lastIndex() { return (maximum - minimum) / step; }

        int valueAt(int index) { return minimum + index * step; }

        boolean contains(int value) { return value >= minimum && value <= maximum; }

        boolean canSet(int value) { return contains(value) && (value - minimum) % step == 0; }

        int nearestIndex(int value) {
            return Math.min(lastIndex(), Math.max(0, (value - minimum + step / 2) / step));
        }
    }

    private Range range;
    private Integer readback;
    private Integer preview;
    private boolean tracking;

    void reset(Range nextRange, Integer nextReadback) {
        range = nextRange != null && nextReadback != null && nextRange.contains(nextReadback) ? nextRange : null;
        readback = nextReadback;
        cancel();
    }

    boolean available() { return range != null; }

    boolean tracking() { return tracking; }

    Integer preview() { return preview; }

    int lastIndex() { return range == null ? 0 : range.lastIndex(); }

    int readbackIndex() { return range == null ? 0 : range.nearestIndex(readback); }

    void beginTouch() {
        tracking = available();
        preview = null;
    }

    void advancePreview(int index, boolean fromUser) {
        if (!fromUser || !available() || index < 0 || index > range.lastIndex()) return;
        int value = range.valueAt(index);
        preview = readback == value ? null : value;
    }

    Integer releaseTouch() {
        if (!tracking) return null;
        tracking = false;
        return commitPreview();
    }

    Integer confirmPreview() { return tracking ? null : commitPreview(); }

    void cancel() {
        tracking = false;
        preview = null;
    }

    private Integer commitPreview() {
        Integer selected = preview;
        preview = null;
        return selected;
    }
}
