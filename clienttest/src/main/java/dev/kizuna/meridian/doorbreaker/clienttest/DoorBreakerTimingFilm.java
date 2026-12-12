package dev.kizuna.meridian.doorbreaker.clienttest;

import static dev.kizuna.meridian.doorbreaker.clienttest.DoorBreakerMotionClientTest.PREFIX;

import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastEntry;
import dev.kizuna.meridian.technique.server.TechniqueCastEndReason;
import dev.kizuna.meridian.technique.server.TechniqueCastEnded;
import dev.kizuna.meridian.technique.server.TechniqueService.StaggerKind;
import dev.kizuna.meridian.technique.server.TechniqueState;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.illager.Vindicator;
import net.minecraft.world.phys.Vec3;

/**
 * 时机实拍：对方出受击打不断的破盾（{@code hook}），叩门赶在它出手前敲中就截断，敲晚了截不断；
 * 掩门躲过它、在它收势时砍中就加重。最后换一只开着 AI 的卫道士，让它自己见起手出叩门。
 *
 * <p>每个玩家场景从侧面、斜后方各拍一遍，一 tick 一张。每一 tick 双方在放什么、硬直剩多少、掉没掉血记进
 * {@code timing-results.txt}，拼片时照它标时刻。该截断的没截断、不该截断的截断了，本场失败。</p>
 */
final class DoorBreakerTimingFilm {
    private static final String OPPONENT_MOVE = PREFIX + "hook";
    private static final String INTERCEPT_MOVE = PREFIX + "knock";
    private static final String PUNISH_MOVE = PREFIX + "close";
    private static final String REPORT = "timing-results.txt";
    private static final double DISTANCE = 1.8;
    private static final Vec3 OPPONENT_FEET = new Vec3(0.5, 0, 0.5 + DISTANCE);
    /** 斜后方机位：站在出手者右后方，看两人中间。 */
    private static final Vec3 BACK_CAMERA_FEET = new Vec3(-2.4, 0.5, -2.2);
    private static final Vec3 BACK_VIEW = new Vec3(0.5, 1.1, 0.5 + DISTANCE / 2);
    private static final int LEAD_TICKS = 6;
    /** 对方起手后第几 tick 出叩门：叩门九 tick 后敲中，破盾二十一 tick 后出手，早的赶得上，晚的赶不上。 */
    private static final int EARLY_KNOCK = 4;
    private static final int LATE_KNOCK = 16;
    private static final int AI_FILM_TICKS = 700;
    private static final int AI_AFTER_TICKS = 30;
    /** 对方那一式被打断后，往回看这么多 tick 内卫道士出过叩门，才算是它截断的。 */
    private static final int AI_CREDIT_TICKS = 20;
    /** 类人大脑的「不退」职守标签：开着 AI 的卫道士挨了打也站着接招，不退出镜头。 */
    private static final String STAND_GROUND_TAG = "meridian_humanoid.duty.stand_ground";
    private static final int SCENE_TICKS = 70;

    /** 一个场景：文件名、出手者出哪一式、对方起手后第几 tick 出、对方那一式该不该被截断。 */
    private record Scene(String name, String move, int delay, boolean broken) { }

    private static final List<Scene> SCENES = List.of(
            new Scene("intercept", INTERCEPT_MOVE, EARLY_KNOCK, true /* broken */),
            new Scene("intercept_late", INTERCEPT_MOVE, LATE_KNOCK, false /* broken */),
            new Scene("punish", PUNISH_MOVE, 0, false /* broken */));

    /** 对方此刻的样子：在放哪一式（没有是空串）、受击硬直还剩多少毫秒、血量。 */
    private record Moment(String casting, long staggerMillis, float health) { }

    private final Stage stage;
    private final List<String> lines = new ArrayList<>();
    /** 不对的场景：先都拍完再报，坏了哪一场也看得到别的。 */
    private final List<String> failures = new ArrayList<>();
    /** 结束了的施放，按先后。 */
    private final List<TechniqueCastEnded> ended = new CopyOnWriteArrayList<>();

    private DoorBreakerTimingFilm(Stage stage) {
        // 只由 run 建一次。
        this.stage = stage;
    }

    /** 假玩家已经进服、站好。逐场拍，结果不论过没过都写出来。 */
    static void run(Stage stage) {
        var film = new DoorBreakerTimingFilm(stage);
        stage.onServer(server -> TechniqueFabric.service().addCastEndListener(film.ended::add));
        try {
            film.side();
            SCENES.forEach(scene -> film.play(scene, "side"));
            stage.look(stage.at(BACK_CAMERA_FEET), stage.at(BACK_VIEW));
            SCENES.forEach(scene -> film.play(scene, "back"));
            film.side();
            film.brain();
        } finally {
            stage.write(REPORT, String.join("", film.lines));
        }
        if (!film.failures.isEmpty()) {
            throw new AssertionError("时机不对：" + film.failures);
        }
    }

    private void side() {
        // 正侧面机位，和打击反馈那几段同一个。
        Vec3 camera = stage.at(DoorBreakerMotionClientTest.SIDE_CAMERA);
        stage.look(camera.subtract(0, DoorBreakerMotionClientTest.CAMERA_EYE, 0),
                camera.add(-1, DoorBreakerMotionClientTest.CAMERA_DROP, 0));
    }

    private void play(Scene scene, String view) {
        // 对方先起手，隔 delay 出手；从起手前几 tick 拍到两边都收完。
        UUID opponent = opponent();
        ended.clear();
        String name = scene.name() + "_" + view;
        roll(name, 0, LEAD_TICKS, opponent);
        stage.onServer(server -> DoorBreakerMotionClientTest.castId(living(server.overworld().getEntity(opponent)),
                OPPONENT_MOVE, CastEntry.AUTO));
        List<Moment> moments = new ArrayList<>(roll(name, LEAD_TICKS, scene.delay(), opponent));
        stage.onServer(server -> DoorBreakerMotionClientTest.castId(DoorBreakerMotionClientTest.striker,
                scene.move(), CastEntry.AUTO));
        moments.addAll(roll(name, LEAD_TICKS + scene.delay(), SCENE_TICKS, opponent));
        stage.command("tick unfreeze");
        stage.pause(DoorBreakerMotionClientTest.BETWEEN_MOVES_TICKS);
        judge(scene, name, opponent, moments);
    }

    private void judge(Scene scene, String name, UUID opponent, List<Moment> moments) {
        // 截断看对方那一式怎么结束的。截断和加重都要打出受击硬直；敲晚了的那场只记不核。掉血要真有，不然是没打着。
        TechniqueCastEndReason reason = ended.stream().filter(cast -> cast.entityUuid().equals(opponent))
                .findFirst().map(TechniqueCastEnded::reason).orElse(null);
        boolean broken = interrupted(reason);
        long stagger = moments.stream().mapToLong(Moment::staggerMillis).max().orElse(0);
        boolean hurt = moments.getLast().health() < moments.getFirst().health();
        String result = String.format(Locale.ROOT, "%s 对方那一式结束=%s 最长硬直=%d 毫秒 打中=%s", name, reason,
                stagger, hurt);
        lines.add("# " + result + '\n');
        boolean staggered = stagger > 0 || scene.delay() == LATE_KNOCK;
        if (reason == null || broken != scene.broken() || !staggered || !hurt) {
            failures.add("应当截断=" + scene.broken() + "：" + result);
        }
    }

    private void brain() {
        // 出手的换成一只开着 AI 的真炁卫道士：对面盯着它反复起手，拍到它自己用叩门截断为止。决策有节拍，不保证第一次就接上。
        UUID opponent = opponent();
        Vec3 feet = stage.at(DoorBreakerMotionClientTest.PLAYER_FEET);
        stage.onServer(server -> DoorBreakerMotionClientTest.striker.snapTo(feet.x, feet.y, feet.z - DISTANCE * 4));
        UUID fighter = spawn(feet);
        stage.onServer(server -> {
            var mob = (Mob) server.overworld().getEntity(fighter);
            TechniqueFabric.service().learn(fighter, PREFIX + "upper");
            mob.addTag(STAND_GROUND_TAG);
            mob.setTarget(living(server.overworld().getEntity(opponent)));
            ((Mob) server.overworld().getEntity(opponent)).setTarget(mob);
        });
        ended.clear();
        var fighterMoves = new TreeMap<String, Integer>();
        int starts = 0;
        int lastKnock = -AI_CREDIT_TICKS - 1;
        int caught = -1;
        for (int tick = 0; tick < AI_FILM_TICKS && (caught < 0 || tick < caught + AI_AFTER_TICKS); tick++) {
            String move = casting(fighter);
            fighterMoves.merge(move.isEmpty() ? "-" : move, 1, Integer::sum);
            lastKnock = move.equals(INTERCEPT_MOVE) ? tick : lastKnock;
            // 卫道士自己正出着招就接不了，等它空下来对面再起手，免得白白耗掉对面的冷却。
            if (caught < 0 && move.isEmpty() && casting(opponent).isEmpty() && startAgain(opponent)) {
                starts++;
            }
            roll("brain_side", tick, 1, opponent);
            if (caught < 0 && tick - lastKnock <= AI_CREDIT_TICKS && brokenBy(opponent)) {
                caught = tick;
            }
        }
        String trace = "对方起手 " + starts + " 次，卫道士各式 tick 数 " + fighterMoves;
        lines.add("# brain_side 卫道士自己截断在第 " + (caught + 1) + " 张；" + trace + "\n");
        stage.command("tick unfreeze");
        if (caught < 0) {
            failures.add("卫道士 " + AI_FILM_TICKS + " tick 里没有自己用叩门截断过：" + trace);
        }
    }

    private boolean brokenBy(UUID opponent) {
        // 对方有一式被打断收场就算断了；用过的结束记录清掉，免得下一 tick 再算一次。
        boolean broken = ended.stream().anyMatch(cast -> cast.entityUuid().equals(opponent)
                && interrupted(cast.reason()));
        ended.clear();
        return broken;
    }

    private static boolean interrupted(TechniqueCastEndReason reason) {
        // 敲中打出硬直时这一式以 STAGGERED 收场，别的打断是 INTERRUPTED，两样都算截断。
        return reason == TechniqueCastEndReason.INTERRUPTED || reason == TechniqueCastEndReason.STAGGERED;
    }

    private boolean startAgain(UUID opponent) {
        // 对面再起一次手；还在硬直里就算了，下一 tick 再来。先养好，免得拍到一半被打死。交回起没起成手。
        stage.command("meridian body heal " + opponent + " all");
        return stage.computeOnServer(server -> {
            if (TechniqueFabric.service().staggerRemainingMillis(opponent) != 0) {
                return false;
            }
            return DoorBreakerMotionClientTest.tryCast(living(server.overworld().getEntity(opponent)), OPPONENT_MOVE);
        });
    }

    private UUID opponent() {
        // 场上清空、养好出手者、停住时间，再生一只关了 AI、面朝出手者的真炁卫道士。
        Vec3 feet = stage.at(DoorBreakerMotionClientTest.PLAYER_FEET);
        stage.onServer(server -> {
            server.overworld().getEntitiesOfClass(Mob.class,
                    DoorBreakerMotionClientTest.MOB_BOX.inflate(8).move(feet)).forEach(Entity::discard);
            DoorBreakerMotionClientTest.striker.snapTo(feet.x, feet.y, feet.z, 0, 0);
        });
        DoorBreakerMotionClientTest.refill(stage);
        UUID uuid = spawn(stage.at(OPPONENT_FEET));
        stage.onServer(server -> {
            var mob = (Vindicator) server.overworld().getEntity(uuid);
            TechniqueFabric.service().learn(uuid, PREFIX + "upper");
            TechniqueFabric.service().learn(uuid, PREFIX + "middle");
            mob.setNoAi(true /* noAi */);
            mob.setYRot(DoorBreakerMotionClientTest.FACING_NORTH);
            mob.setYHeadRot(DoorBreakerMotionClientTest.FACING_NORTH);
            mob.setYBodyRot(DoorBreakerMotionClientTest.FACING_NORTH);
        });
        return uuid;
    }

    private UUID spawn(Vec3 feet) {
        // 先停住时间再生，免得它一落地就自己动手。
        stage.command("tick freeze");
        stage.command(String.format(Locale.ROOT, "meridian humanoid spawn minecraft:vindicator %s %.2f %.2f %.2f",
                DoorBreakerMotionClientTest.TRUE_QI, feet.x, feet.y, feet.z));
        stage.settle();
        return stage.computeOnServer(server -> server.overworld().getEntitiesOfClass(Vindicator.class,
                DoorBreakerMotionClientTest.MOB_BOX.inflate(DISTANCE).move(feet)).stream()
                .min((left, right) -> Double.compare(left.distanceToSqr(feet), right.distanceToSqr(feet)))
                .orElseThrow().getUUID());
    }

    private List<Moment> roll(String name, int first, int ticks, UUID opponent) {
        // 一 tick 拍一张并记一行，文件名和行号一一对应。
        var moments = new ArrayList<Moment>();
        for (int tick = first; tick < first + ticks; tick++) {
            DoorBreakerMotionClientTest.film(stage, name, tick, 1);
            Moment moment = moment(opponent);
            moments.add(moment);
            lines.add(String.format(Locale.ROOT, "%s\t%d\t%s\t%d\t%.2f%n", name, tick + 1, moment.casting(),
                    moment.staggerMillis(), moment.health()));
        }
        return moments;
    }

    private Moment moment(UUID opponent) {
        // 打死了的实体已经不在世界里，按没在放、没血算。
        String casting = casting(opponent);
        return stage.computeOnServer(server -> {
            Entity entity = server.overworld().getEntity(opponent);
            return entity == null ? new Moment("", 0, 0) : new Moment(casting,
                    TechniqueFabric.service().staggerRemainingMillis(opponent, StaggerKind.HIT),
                    living(entity).getHealth());
        });
    }

    private String casting(UUID entity) {
        // 正在放哪一式；没在放或身体不在了是空串。
        return stage.computeOnServer(server -> TechniqueFabric.service().observe(entity)
                .map(observation -> TechniqueState.read(observation.body()).getActiveCast()
                        .getRequest().getTechnique().getId())
                .orElse(""));
    }

    private static LivingEntity living(Entity entity) {
        // 场上的都是卫道士或玩家。
        return (LivingEntity) entity;
    }
}
