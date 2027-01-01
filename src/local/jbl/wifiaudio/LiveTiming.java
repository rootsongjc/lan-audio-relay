package local.jbl.wifiaudio;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLongArray;

final class LiveTiming {
    enum Event {
        RECORD("record"), PCM("first PCM"), SIGNAL("first signal"),
        SET("URI call"), SET_OK("URI OK"), PLAY("Play call"), PLAY_OK("Play OK"),
        GET("GET"), WRITE("payload write");

        final String label;
        Event(String label) { this.label = label; }
    }

    private final long started = System.nanoTime();
    private final AtomicLongArray times = new AtomicLongArray(Event.values().length);

    void mark(Event event) {
        if (times.get(event.ordinal()) == 0) {
            times.compareAndSet(event.ordinal(), 0, Math.max(1, System.nanoTime() - started));
        }
    }

    long elapsedMs(Event event) {
        long nanos = times.get(event.ordinal());
        return nanos == 0 ? -1 : TimeUnit.NANOSECONDS.toMillis(nanos);
    }

    String summary() {
        StringBuilder result = new StringBuilder("Since live session setup (ms)");
        for (Event event : Event.values()) {
            if (event == Event.SET || event == Event.GET) result.append('\n');
            else result.append(" · ");
            long ms = elapsedMs(event);
            result.append(event.label).append(' ').append(ms < 0 ? "–" : Long.toString(ms));
        }
        return result.toString();
    }
}
