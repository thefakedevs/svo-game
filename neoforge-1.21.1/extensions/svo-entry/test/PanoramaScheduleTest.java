import java.time.LocalTime;
import ru.lavafrai.svocraft.entry.PanoramaSchedule;
import static ru.lavafrai.svocraft.entry.PanoramaSchedule.Phase.*;

public final class PanoramaScheduleTest {
    public static void main(String[] args) {
        expect("00:00", NIGHT, NIGHT, 0);
        expect("04:35", NIGHT, NIGHT, 0);
        expect("04:40", NIGHT, PREDAWN, .5f);
        expect("04:45", PREDAWN, PREDAWN, 0);
        expect("05:00", PREDAWN, PREDAWN, 0);
        expect("05:55", PREDAWN, SUNRISE, .5f);
        expect("06:00", SUNRISE, SUNRISE, 0);
        expect("07:55", SUNRISE, MORNING, .5f);
        expect("09:00", MORNING, MORNING, 0);
        expect("11:25", MORNING, NOON, .5f);
        expect("12:00", NOON, NOON, 0);
        expect("14:25", NOON, AFTERNOON, .5f);
        expect("15:00", AFTERNOON, AFTERNOON, 0);
        expect("17:20", AFTERNOON, AFTERNOON, 0);
        expect("17:25", AFTERNOON, SUNSET, .5f);
        expect("18:00", SUNSET, SUNSET, 0);
        expect("19:25", SUNSET, TWILIGHT, .5f);
        expect("20:00", TWILIGHT, TWILIGHT, 0);
        expect("21:55", TWILIGHT, NIGHT, .5f);
        expect("22:00", NIGHT, NIGHT, 0);
        expect("23:59:59.999", NIGHT, NIGHT, 0);

        int transitionSeconds = 0;
        for (int second = 0; second < 86400; second++) {
            var result = PanoramaSchedule.at(LocalTime.ofSecondOfDay(second));
            if (result.current() != result.next()) {
                transitionSeconds++;
                if (!(result.blend() > 0 && result.blend() < 1)) {
                    throw new AssertionError("Invalid blend at second " + second);
                }
            } else if (result.blend() != 0) {
                throw new AssertionError("Single phase has nonzero blend");
            }
        }
        if (transitionSeconds != 8 * 599) throw new AssertionError(transitionSeconds);
        System.out.println("PASS: 21 exact times, midnight, all 86400 seconds, eight 10 minute transitions");
    }

    private static void expect(String time, PanoramaSchedule.Phase first, PanoramaSchedule.Phase second, float blend) {
        var actual = PanoramaSchedule.at(LocalTime.parse(time));
        if (actual.current() != first || actual.next() != second || Math.abs(actual.blend() - blend) > .0001f) {
            throw new AssertionError(time + ": " + actual);
        }
    }
}
