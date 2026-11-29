package dev.kizuna.meridian.doorbreaker.test;

import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastPhase;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueProgress;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import java.util.List;

/** 万门一斩两刀：1.2 秒前荡轻击与 2.9 秒落地重劈，以及起手被僵直打断时的结算。 */
public final class DoorBreakerFinaleGameTest {
    private static final long SWING_MILLIS = 1200;
    private static final long CLEAVE_MILLIS = 2900;
    private static final long INTERRUPT_MILLIS = 1400;
    private static final double SWING_MULTIPLIER = 0.8;
    private static final double CLEAVE_MULTIPLIER = 2.0;
    private static final double RATIO_TOLERANCE = 0.001;
    private static final float NEAR_DISTANCE = 2;
    /** 前荡轻击出手 2.5 米、落地重劈 4 米，各加铁斧长 0.7 米：4 格在两刀之间。 */
    private static final float FAR_DISTANCE = 4;
    private static final double NO_LOSS = 0;
    private static final long SETTLE_TICKS = 3;
    private static final int TEST_TICKS = 120;

    @GameTest(maxTicks = TEST_TICKS)
    public void swingHitsOnlyTheNearTargetBeforeTheLandingCleave(GameTestHelper context) {
        // 前荡轻击只够到身前 2 格，落地重劈再砍身前目标并够到 4 格外的目标。
        FinaleRun run = FinaleRun.start(context, NEAR_DISTANCE, FAR_DISTANCE);
        long afterSwing = run.tickAt(SWING_MILLIS) + 1;
        long afterCleave = run.tickAt(CLEAVE_MILLIS) + SETTLE_TICKS;
        context.failIfEver(() -> {
            long tick = run.advance();
            if (tick == afterSwing) {
                double ratio = run.swingDose() / run.cleaveDose();
                context.assertTrue(Math.abs(ratio - SWING_MULTIPLIER / CLEAVE_MULTIPLIER) < RATIO_TOLERANCE,
                        "两刀剂量比不是 " + SWING_MULTIPLIER + " : " + CLEAVE_MULTIPLIER + "：" + ratio);
                run.assertLosses(context, run.swingDose(), NO_LOSS, "前荡轻击后");
            }
            if (tick == afterCleave) {
                context.assertTrue(run.strikeMillis().equals(List.of(SWING_MILLIS, CLEAVE_MILLIS)),
                        "出刀时刻与目录不符：" + run.strikeMillis());
                run.assertLosses(context, run.swingDose() + run.cleaveDose(), run.cleaveDose(), "落地重劈后");
                context.succeed();
            }
        });
    }

    @GameTest(maxTicks = TEST_TICKS)
    public void staggerInWarmupKeepsTheSwingAndDropsTheCleave(GameTestHelper context) {
        // 起手 1.4 秒被僵直打断：已结算的轻击不撤销，此后不再出落地重劈。
        FinaleRun run = FinaleRun.start(context, NEAR_DISTANCE, FAR_DISTANCE);
        long interruptTick = run.tickAt(INTERRUPT_MILLIS);
        long afterCleave = run.tickAt(CLEAVE_MILLIS) + SETTLE_TICKS;
        context.failIfEver(() -> {
            long tick = run.advance();
            if (tick == interruptTick) {
                CastPhase phase = run.interrupt();
                context.assertTrue(phase == CastPhase.INTERRUPTED, "起手 1.4 秒没有被僵直打断：" + phase);
                run.assertLosses(context, run.swingDose(), NO_LOSS, "打断时");
            }
            if (tick == afterCleave) {
                context.assertTrue(run.strikeMillis().equals(List.of(SWING_MILLIS)),
                        "打断后仍然出刀：" + run.strikeMillis());
                run.assertLosses(context, run.swingDose(), NO_LOSS, "原定重劈时刻之后");
                TechniqueProgress progress = run.progress();
                context.assertTrue(!progress.hasActiveCast(), "打断后仍保留施放记录");
                context.assertTrue(progress.getLastCast().getEnding() == CastPhase.INTERRUPTED,
                        "上一式没有记为打断：" + progress.getLastCast().getEnding());
                context.succeed();
            }
        });
    }
}
