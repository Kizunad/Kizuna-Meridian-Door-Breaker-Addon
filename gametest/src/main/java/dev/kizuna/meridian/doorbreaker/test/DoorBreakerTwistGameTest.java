package dev.kizuna.meridian.doorbreaker.test;

import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.world.TechniqueExploitScope;
import dev.kizuna.meridian.technique.fabric.world.TechniquePlacementScope;
import dev.kizuna.meridian.technique.fabric.world.TechniqueWorldEffects;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.EffectIntent;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.Hand;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.HeldItemRules;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueEffect;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.WeaponStrike;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.WeaponStrikeIntent;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.illager.Vindicator;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * 第③批（TWIST-WIRING）：破门斩六式写了却没生效的式效果，逐式各一条。
 * 目录里这一式的打击原样取出，交给功法库真实的世界执行器打一下，核落点、站位、接续真的发生；
 * 数据由 handoff/twist-wiring/apply_batch3.py 写进目录。主线目录上跑，这几条全红。
 */
public final class DoorBreakerTwistGameTest {
    private static final String PREFIX = "meridian_door_breaker:";
    private static final String BOOK = PREFIX + "door_breaker";
    private static final int TIMEOUT = 120;
    private static final double ACTOR_X = 3.5;
    private static final double ACTOR_Z = 1.5;
    private static final int GROUND = 1;
    private static final int FLOOR = 9;
    private static final float FACING_SOUTH = 0;
    private static final float FACING_NORTH = 180;
    /** 目标站在身前这么远：每一式都够得着。 */
    private static final double APART = 1.6;
    /** 拉近那一式把靶子再往外摆这么远，两人相距 2.6 格，仍在勾斧三格的够距以内。 */
    private static final double PULL_ROOM = 1;
    /** 目标血量：比任何一下都多，打不死。 */
    private static final float TOUGH = 1000;
    /** 站位：打完看这么多刻，人滑停了再量。 */
    private static final int SLIDE_TICKS = 30;
    /** 逼退：比原先远出这么多才算推开；拉近：近这么多才算拉过来。 */
    private static final double MOVED = 0.2;
    /** 逼退时人不该被抛起来（原版受击击退会抛）。 */
    private static final double NOT_LIFTED = 0.2;
    /** 举盾要过这么多刻才真挡得住（原版盾的举盾延迟）。 */
    private static final int SHIELD_READY_TICKS = 8;
    /** 勾盾以后隔这么多刻再连劈，盾还在破盾冷却里（勾斧破盾 5 秒）。 */
    private static final int AFTER_HOOK_TICKS = 2;
    private static final Map<UUID, String> LANDINGS = new ConcurrentHashMap<>();
    private static boolean listening;

    @GameTest(maxTicks = TIMEOUT)
    public void cleaveLandsOnTheArms(GameTestHelper test) {
        // 落点：平视劈下，落在肩臂。
        lands(test, "cleave", "cleave", "arms");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void sweepLandsOnTheLegs(GameTestHelper test) {
        // 落点：平视横扫，落在小腿。
        lands(test, "sweep", "sweep", "legs");
    }

    @GameTest(maxTicks = TIMEOUT)
    public void ramShovesTheTargetBack(GameTestHelper test) {
        // 逼退：撞中以后人贴地滑开，不被原版击退抛起来。
        shove(test, "ram", "ram", true);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void finaleShovesTheTargetBack(GameTestHelper test) {
        // 逼退：落地重劈把面前的人往后推开。
        shove(test, "finale", "finale", true);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void hookDragsTheTargetIn(GameTestHelper test) {
        // 拉近：斧背倒钩把人往身前带。
        shove(test, "hook", "hook", false);
    }

    @GameTest(maxTicks = TIMEOUT)
    public void chainCutsThroughAShieldTheHookBroke(GameTestHelper test) {
        // 接续：先勾斧破盾，对方再把盾举起来；破盾冷却里连门三斧照样砍进去。
        // 对照：同样举着盾、没被破过的人，第一斧被盾挡下。
        listen();
        floor(test);
        Mob actor = actor(test, 0);
        Mob broken = target(test, 0, true);
        Mob control = actor(test, 4);
        Mob held = target(test, 4, true);
        raiseShield(broken);
        raiseShield(held);
        var heldOn = ConcurrentHashMap.<UUID>newKeySet();
        test.runAfterDelay(SHIELD_READY_TICKS, () -> {
            strike(actor, broken, "hook", "hook");
            test.assertTrue(TechniqueExploitScope.shieldDown(broken), "勾斧没破开盾，测不出接续");
            raiseShield(broken);
        });
        test.runAfterDelay(SHIELD_READY_TICKS * 2 + AFTER_HOOK_TICKS, () -> {
            test.assertTrue(broken.isBlocking() && held.isBlocking(), "两边的盾都该举着");
            float[] before = {broken.getHealth(), held.getHealth()};
            try (var hold = TechniqueExploitScope.listen((entity, exploit) -> heldOn.add(entity.getUUID()))) {
                strike(actor, broken, "chain", "chain_first");
                strike(control, held, "chain", "chain_first");
            }
            test.assertTrue(heldOn.contains(broken.getUUID()), "接续：对方盾已被破，连门第一斧的接续没成立");
            test.assertTrue(!heldOn.contains(held.getUUID()), "接续：盾没被破也成立了");
            test.assertTrue(broken.getHealth() < before[0], "接续：盾已被破，第一斧还是被举起的盾挡下了");
            test.assertTrue(held.getHealth() == before[1], "对照：没被破的盾没挡住第一斧，测不出不可挡");
            test.succeed();
        });
    }

    private static void lands(GameTestHelper test, String form, String group, String expected) {
        // 施放者平视对方躯干出这一下，落点要落在目录写的主组。
        listen();
        floor(test);
        Mob actor = actor(test, 0);
        Mob target = target(test, 0, false);
        actor.lookAt(EntityAnchorArgument.Anchor.EYES,
                TechniquePlacementScope.gazePoint(actor, target, TechniquePlacementScope.Lean.LEVEL));
        actor.setYRot(FACING_SOUTH);
        actor.setYHeadRot(FACING_SOUTH);
        float before = target.getHealth();
        strike(actor, target, form, group);
        test.assertTrue(target.getHealth() < before, "这一下没打中，测不出落点 " + form);
        String landed = LANDINGS.get(target.getUUID());
        test.assertTrue(expected.equals(landed), "落点：平视这一下落在 " + landed + "，目录写的是 " + expected + " " + form);
        test.succeed();
    }

    private static void shove(GameTestHelper test, String form, String group, boolean push) {
        // 目标站在石地上，有重力、没有自主行动；打一下，等它滑停，量和施放者的水平距离。
        floor(test);
        Mob actor = actor(test, 0);
        Mob target = target(test, 0, false);
        if (!push) {
            // 拉近要留出拉的余地：贴得太近，去掉两人身宽和留的缝只剩半格多，拉不出看得见的距离；勾斧够得着三格。
            target.snapTo(target.getX(), target.getY(), target.getZ() + PULL_ROOM, target.getYRot(), 0);
        }
        // 没有自主行动（目标已清空），但要有物理：无 AI 的生物不走速度，推不动。
        target.setNoAi(false /* noAi */);
        target.setNoGravity(false /* noGravity */);
        // 刚摆好的这一刻还没落地判定；靶子就站在石地上，按站稳算：站位不按腾空折算，原版击退在地上才往上抛，
        // 主线（原版击退）上「没被抛起来」这一条才红得出来。
        target.setOnGround(true /* onGround */);
        Vec3 start = target.position();
        double[] highest = {start.y};
        float before = target.getHealth();
        strike(actor, target, form, group);
        test.assertTrue(target.getHealth() < before, "这一下没打中，测不出站位 " + form);
        test.startSequence()
                .thenExecuteFor(SLIDE_TICKS, () -> highest[0] = Math.max(highest[0], target.getY()))
                .thenExecute(() -> {
                    double was = flat(start, actor.position());
                    double now = flat(target.position(), actor.position());
                    if (push) {
                        test.assertTrue(now > was + MOVED, "逼退：人没被推开 " + was + " → " + now + " " + form);
                        test.assertTrue(highest[0] - start.y < NOT_LIFTED,
                                "逼退：人被原版击退抛起来了，高出 " + (highest[0] - start.y) + " " + form);
                    } else {
                        test.assertTrue(now < was - MOVED, "拉近：人没被拉过来 " + was + " → " + now + " " + form);
                    }
                })
                .thenSucceed();
    }

    private static void strike(Mob actor, LivingEntity target, String form, String group) {
        // 从启动后的功法服务取这一式，按防重组挑出目录里那一下，原样交给世界执行器；只许打这一个目标。
        var registry = TechniqueFabric.service().registry();
        var definition = registry.findLatest(PREFIX + form).orElseThrow();
        WeaponStrike strike = definition.getEffectsList().stream()
                .filter(TechniqueEffect::hasWeaponStrike).map(TechniqueEffect::getWeaponStrike)
                .filter(candidate -> candidate.getDedupGroup().equals(group))
                .findFirst().orElseThrow(() -> new IllegalStateException(form + " 没有 " + group + " 这一下"));
        HeldItemRules rules = registry.books().stream().filter(book -> book.getId().equals(BOOK))
                .findFirst().orElseThrow().getHeldItemRules();
        EffectIntent intent = EffectIntent.newBuilder()
                .setCastId(UUID.randomUUID().toString())
                .setEffectId(group)
                .setSelectedHand(Hand.MAIN_HAND)
                .setWeaponStrike(WeaponStrikeIntent.newBuilder().setStrike(strike).setHeldItemRules(rules))
                .build();
        Set<LivingEntity> only = Set.of(target);
        new TechniqueWorldEffects(actor, () -> TechniqueWorldEffects.Policy.MOB, only::contains,
                (striker, source, hit) -> hit.run(), "meridian_door_breaker").strike(intent);
    }

    private static void listen() {
        // 受伤入口里落点还绑着，这时问得到组；只记，不拦伤害；只登记一次。
        if (listening) {
            return;
        }
        listening = true;
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            TechniquePlacementScope.aimedGroup(entity, source)
                    .ifPresent(group -> LANDINGS.put(entity.getUUID(), group));
            return true;
        });
    }

    private static void floor(GameTestHelper test) {
        // 结构底层铺石头；重复铺不影响。
        for (int x = 0; x < FLOOR; x++) {
            for (int z = 0; z < FLOOR; z++) {
                test.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
    }

    private static Mob actor(GameTestHelper test, double east) {
        // 卫道士持铁斧朝南站定、平视，副手空着即双手握持。
        Vindicator actor = test.spawnWithNoFreeWill(EntityTypes.VINDICATOR, BlockPos.containing(ACTOR_X, GROUND, 1));
        actor.setNoAi(true /* noAi */);
        actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
        Vec3 at = test.absoluteVec(new Vec3(ACTOR_X + east, GROUND, ACTOR_Z));
        actor.snapTo(at.x, at.y, at.z, FACING_SOUTH, 0);
        actor.setYHeadRot(FACING_SOUTH);
        return actor;
    }

    private static Mob target(GameTestHelper test, double east, boolean facing) {
        // 另一个卫道士当靶子：站在施放者身前，血给足；facing 时转身朝北对着施放者。
        Vindicator target = test.spawnWithNoFreeWill(EntityTypes.VINDICATOR, BlockPos.containing(ACTOR_X, GROUND, 1));
        target.setNoAi(true /* noAi */);
        target.setNoGravity(true /* noGravity */);
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(TOUGH);
        target.setHealth(TOUGH);
        float yaw = facing ? FACING_NORTH : FACING_SOUTH;
        Vec3 at = test.absoluteVec(new Vec3(ACTOR_X + east, GROUND, ACTOR_Z + APART));
        target.snapTo(at.x, at.y, at.z, yaw, 0);
        target.setYHeadRot(yaw);
        return target;
    }

    private static void raiseShield(Mob target) {
        // 副手举盾，朝北对着施放者。
        target.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        target.startUsingItem(InteractionHand.OFF_HAND);
    }

    private static double flat(Vec3 a, Vec3 b) {
        // 水平距离。
        return Math.hypot(a.x - b.x, a.z - b.z);
    }
}
