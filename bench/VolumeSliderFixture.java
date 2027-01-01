package local.jbl.wifiaudio;

final class VolumeSliderFixture {
    public static void main(String[] args) {
        VolumeSlider slider = new VolumeSlider();
        VolumeSlider.Range range = VolumeSlider.Range.verified(10, 23, 4);
        require(range.lastIndex() == 3 && range.valueAt(3) == 22 && !range.canSet(23), "stepped endpoint bound");
        require(VolumeSlider.Range.verified(0, 90, 0) == null, "invalid step");
        require(VolumeSlider.Range.verified(-1, 90, 1) == null, "unknown minimum");
        slider.reset(range, 14);
        require(slider.readbackIndex() == 1 && slider.preview() == null, "authoritative readback");
        slider.advancePreview(2, false);
        require(slider.confirmPreview() == null, "programmatic progress never previews or commits");

        slider.beginTouch();
        slider.advancePreview(0, true);
        slider.advancePreview(2, true);
        slider.advancePreview(3, true);
        require(slider.preview() == 22 && slider.confirmPreview() == null, "drag previews only");
        require(slider.releaseTouch() == 22 && slider.releaseTouch() == null, "one touch release commit");

        slider.beginTouch();
        slider.advancePreview(3, true);
        slider.cancel();
        require(slider.releaseTouch() == null && slider.preview() == null, "cancelled drag");
        slider.beginTouch();
        slider.advancePreview(1, true);
        require(slider.releaseTouch() == null, "unchanged drag");

        slider.advancePreview(2, true);
        slider.advancePreview(3, true);
        require(slider.releaseTouch() == null && slider.preview() == 22, "non-touch preview needs confirmation");
        require(slider.confirmPreview() == 22 && slider.confirmPreview() == null, "one non-touch commit");

        slider.beginTouch();
        slider.advancePreview(3, true);
        slider.reset(VolumeSlider.Range.verified(0, 8, 2), 4);
        require(slider.releaseTouch() == null && slider.readbackIndex() == 2, "endpoint changes drop a pending drag");
        slider.reset(null, 4);
        slider.advancePreview(1, true);
        require(!slider.available() && slider.confirmPreview() == null, "failure blocks changes");
        slider.reset(range, 32);
        require(!slider.available(), "out-of-range readback blocks changes");
        slider.reset(range, 15);
        require(slider.available() && slider.readbackIndex() == 1 && slider.confirmPreview() == null,
                "off-grid readback positions thumb without a write");
        System.out.println("Volume grid, touch release/cancel, non-touch confirmation, readback and stale reset passed.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
