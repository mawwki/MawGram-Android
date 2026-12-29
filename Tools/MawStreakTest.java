import com.exteragram.messenger.maw.MawStreakDays;
import java.util.TimeZone;
import java.time.Instant;

public final class MawStreakTest {
    public static void main(String[] args) {
        MawStreakDays s = new MawStreakDays();
        for (int d : new int[]{100, 98, 99}) {
            assert s.add(100, d, true);
            assert !s.add(100, d, true);
            assert s.count(100) == 0;
            assert s.add(100, d, false);
        }
        assert !s.add(100, 101, true) && !s.add(100, 78, true);
        assert s.count(100) == 3 && s.count(101) == 3 && s.count(102) == 0;
        for (int d = 101; d < 500; d++) {
            s = MawStreakDays.load(s.save());
            assert s.add(d,d,true) && s.count(d) == d - 98;
            assert s.add(d,d,false) && s.count(d) == d - 97;
        }
        s.add(501,501,false);
        assert s.count(501) == 0;
        s.add(501,501,true);
        assert s.count(501) == 0;
        s.add(501,500,false);
        s.add(501,500,true);
        assert s.count(501) == 404;
        assert MawStreakDays.load("broken").count(501) == 0;
        TimeZone zone = TimeZone.getTimeZone("Europe/Berlin");
        long now = Instant.parse("2025-03-29T23:05:00Z").toEpochMilli();
        assert MawStreakDays.day(now + 23 * 3600000L, zone) == MawStreakDays.day(now, zone) + 1;
        System.out.println("DM streaks passed including reordered dates, gap, rollover and DST");
    }
}
