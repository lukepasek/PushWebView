package pl.net.xtech.launcher.ble;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reassembles notification chunks into whole lines.
 *
 * A BLE notification carries at most the negotiated MTU minus three bytes, twenty by default,
 * so a JSON object of any substance arrives split across several of them and a burst can put
 * two objects in one. Neither end of that is visible to the characteristic callback, which just
 * gets bytes, so the framing has to be reconstructed here from the newlines the firmware sends.
 *
 * Kept apart from the GATT client precisely because it is the part with edge cases worth
 * testing: a split in the middle of a multi-byte character, a stream that never sends a
 * newline, and a device that uses CRLF.
 */
public class LineAssembler {

    /**
     * Ceiling on the buffer. A firmware that never emits a newline would otherwise grow this
     * without limit for as long as the launcher runs. Well above any plausible sensor frame, so
     * hitting it means the stream is not line delimited and the partial data is worthless.
     */
    static final int MAX_BUFFER = 8192;

    /**
     * Bytes, not characters. Accumulating decoded chars would mean decoding each chunk as it
     * arrives, and a chunk boundary can fall inside a UTF-8 sequence: a degree sign split
     * across two notifications would decode as two replacement characters and stay corrupt
     * once joined. Holding bytes until a newline means the decode always sees a whole line.
     */
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private long droppedOverflows;

    /** Adds a chunk and returns whatever complete lines it finished. */
    public List<String> append(byte[] chunk) {
        List<String> lines = new ArrayList<>();
        if (chunk == null || chunk.length == 0) return lines;

        for (byte b : chunk) {
            if (b == '\n' || b == '\r') {
                // Both terminators end a line, and skipping an empty buffer covers CRLF
                // without needing to remember whether the previous byte was the CR.
                if (buffer.size() > 0) lines.add(take());
                continue;
            }
            buffer.write(b);
        }

        if (buffer.size() > MAX_BUFFER) {
            droppedOverflows++;
            buffer.reset();
        }
        return lines;
    }

    /** Decodes and clears the buffer. The only place bytes become a String. */
    private String take() {
        String s = new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        buffer.reset();
        return s;
    }

    /**
     * Treats whatever is buffered as a line, for a stream with no trailing newline.
     *
     * Called on disconnect rather than on a timer: mid-stream, an unterminated buffer is a
     * frame still arriving, and flushing it on a timeout would cut valid frames in half.
     */
    public String flush() {
        return buffer.size() == 0 ? null : take();
    }

    public void reset() {
        buffer.reset();
    }

    public int pending() {
        return buffer.size();
    }

    public long droppedOverflows() {
        return droppedOverflows;
    }
}
