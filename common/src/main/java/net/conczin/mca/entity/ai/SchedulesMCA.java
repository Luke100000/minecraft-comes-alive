package net.conczin.mca.entity.ai;

import net.conczin.mca.Config;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.entity.schedule.Schedule;
import net.minecraft.world.entity.schedule.ScheduleBuilder;

public interface SchedulesMCA {
    int EVENING = 11000;
    int BEDTIME = 12500;

    //DEFAULT (500 ticks longer awaken)
    Schedule DEFAULT = new ScheduleBuilder(new Schedule())
            .changeActivityAt(10, Activity.IDLE)
            .changeActivityAt(2000, Activity.WORK)
            .changeActivityAt(9000, Activity.MEET)
            .changeActivityAt(EVENING, Activity.IDLE)
            .changeActivityAt(BEDTIME, Activity.REST)
            .build();

    // NIGHT DEFAULT (500 ticks longer awaken)
    Schedule NIGHT_OWL_DEFAULT = new ScheduleBuilder(new Schedule())
            .changeActivityAt(10, Activity.REST)
            .changeActivityAt(12500, Activity.IDLE)
            .changeActivityAt(15000, Activity.WORK)
            .changeActivityAt(18000, Activity.MEET)
            .changeActivityAt(19500, Activity.IDLE)
            .build();

    //DAY GUARD
    Schedule GUARD = guardSchedule()
            .changeActivityAt(10, Activity.WORK)
            .changeActivityAt(9000, Activity.MEET)
            .changeActivityAt(11000, Activity.WORK)
            .changeActivityAt(14000, Activity.IDLE)
            .changeActivityAt(15000, Activity.REST)
            .build();

    //NIGHT GUARD
    Schedule GUARD_NIGHT = guardSchedule()
            .changeActivityAt(10, Activity.REST)
            .changeActivityAt(8000, Activity.IDLE)
            .changeActivityAt(9000, Activity.MEET)
            .changeActivityAt(14000, Activity.WORK)
            .build();

    //Schedule for inn guests
    Schedule GUESTS = new ScheduleBuilder(new Schedule())
            .changeActivityAt(10, Activity.IDLE)
            .changeActivityAt(BEDTIME, Activity.REST)
            .build();

    // Guards share two schedules. Resolve each time through vanilla once, even when
    // many guards need duty checks. A clock jump or builder edit invalidates the result.
    private static ScheduleBuilder guardSchedule() {
        return new ScheduleBuilder(new Schedule() {
            private int lastTime;
            private Activity lastActivity;

            @Override
            public Activity getActivityAt(int time) {
                if (lastActivity == null || lastTime != time) {
                    lastActivity = super.getActivityAt(time);
                    lastTime = time;
                }
                return lastActivity;
            }

            @Override
            protected void ensureTimelineExistsFor(Activity activity) {
                lastActivity = null;
                super.ensureTimelineExistsFor(activity);
            }
        });
    }

    static void bootstrap() {
    }

    static Schedule getTypeSchedule(LivingEntity entity, boolean allowNightOwl, Schedule normalSchedule, Schedule nightSchedule) {
        return (allowNightOwl && entity.getRandom().nextFloat() < Config.getInstance().nightOwlChance) ? nightSchedule : normalSchedule;
    }

    static Schedule getTypeSchedule(LivingEntity entity, Schedule normalSchedule, Schedule nightSchedule) {
        return getTypeSchedule(entity, Config.getInstance().allowAnyNightOwl, normalSchedule, nightSchedule);
    }

    static Schedule getTypeSchedule(LivingEntity entity, boolean allowNightOwl) {
        return getTypeSchedule(entity, allowNightOwl, SchedulesMCA.DEFAULT, SchedulesMCA.NIGHT_OWL_DEFAULT);
    }

    static Schedule getTypeSchedule(LivingEntity entity) {
        return getTypeSchedule(entity, Config.getInstance().allowAnyNightOwl);
    }
}
