import com.exteragram.messenger.maw.MawDeletedMarkers;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Compile alongside MawDeletedMarkers.java, then run with java -ea MawDeletedMarkersTest. */
public final class MawDeletedMarkersTest {
    private static MawDeletedMarkers roundTrip(MawDeletedMarkers source) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        source.writeTo(buffer);
        return MawDeletedMarkers.readFrom(new ByteArrayInputStream(buffer.toByteArray()));
    }

    public static void main(String[] args) throws Exception {
        long first = 12345678901L;
        long second = 22345678901L;
        long channel = 10000000001L;
        MawDeletedMarkers marks = new MawDeletedMarkers();
        assert marks.add(first, 0, 7);
        assert !marks.add(first, 0, 7);
        assert marks.contains(first, 44, 0, 7);
        assert marks.contains(first, -43, 0, 7);
        assert !marks.contains(second, 44, 0, 7);
        assert !marks.contains(first, -channel, channel, 7);
        assert !marks.contains(first, -channel, 44, 7);
        assert !marks.contains(first, 0, 0, 7);
        assert !marks.add(0, 0, 7);
        assert !marks.add(first, 44, 7);
        assert !marks.add(first, -channel, -1);
        assert marks.add(second, -channel, 7);
        assert marks.add(first, -channel, 8);
        marks = roundTrip(marks);
        assert marks.contains(first, 44, 0, 7);
        assert marks.contains(second, -channel, channel, 7);
        assert !marks.contains(first, -channel, channel, 7);
        assert !marks.contains(second, -44, 44, 7);
        assert !marks.contains(second, 44, 0, 7);
        assert !marks.contains(first, -43, 0, 8);
        assert marks.removeOwner(first);
        assert !marks.removeOwner(first);
        marks = roundTrip(marks);
        assert !marks.contains(first, 44, 0, 7);
        assert !marks.contains(first, -channel, channel, 8);
        assert marks.contains(second, -channel, channel, 7);

        for (int i = 1; i <= 4001; ++i) {
            marks.add(first, 0, i);
            marks.add(first, -channel, i);
        }
        marks = roundTrip(marks);
        assert !marks.contains(first, 44, 0, 1);
        assert marks.contains(first, 44, 0, 2);
        assert !marks.contains(first, -channel, channel, 1);
        assert marks.contains(first, -channel, channel, 2);
        assert marks.contains(first, -channel, channel, 4001);
        assert !marks.contains(second, -channel, channel, 7);

        for (byte[] invalid : new byte[][] {new byte[2], "[\"0:7\"]".getBytes("UTF-8")}) {
            try {
                MawDeletedMarkers.readFrom(new ByteArrayInputStream(invalid));
                throw new AssertionError("Corrupt or legacy markers must not be attributed to an account");
            } catch (IOException expected) {
                // Fail closed.
            }
        }
        System.out.println("Deleted marker isolation, limits, reload and logout passed.");
    }
}
