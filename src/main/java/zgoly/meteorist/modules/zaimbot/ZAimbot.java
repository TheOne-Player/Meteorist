package zgoly.meteorist.modules.zaimbot;

import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.containers.WContainer;
import meteordevelopment.meteorclient.gui.widgets.containers.WTable;
import meteordevelopment.meteorclient.gui.widgets.containers.WVerticalList;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.gui.widgets.pressable.WMinus;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.combat.BowAimbot;
import meteordevelopment.meteorclient.utils.entity.EntityAgeTest;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.Target;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.animal.frog.Frog;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.Zoglin;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;
import zgoly.meteorist.modules.ZKillaura;
import zgoly.meteorist.utils.config.MeteoristConfigManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

import static meteordevelopment.meteorclient.gui.renderer.GuiRenderer.COPY;
import static zgoly.meteorist.utils.MeteoristUtils.calculateFov;

public class ZAimbot extends Module {
    private final SettingGroup sgFilter = settings.createGroup("Filter");
    private final SettingGroup sgAim = settings.createGroup("Aim");
    private final SettingGroup sgTraining = settings.createGroup("Training");

    private final Setting<Set<EntityType<?>>> entities = sgFilter.add(new EntityTypeListSetting.Builder()
            .name("entities")
            .description("Entities to aim at.")
            .onlyAttackable()
            .defaultValue(EntityTypes.PLAYER)
            .build()
    );
    private final Setting<Double> range = sgFilter.add(new DoubleSetting.Builder()
            .name("range")
            .description("The maximum range the entity can be to aim at it.")
            .defaultValue(4.5)
            .min(0)
            .sliderMax(6)
            .build()
    );
    private final Setting<EntityAgeTest> passiveMobAgeFilter = sgFilter.add(new EnumSetting.Builder<EntityAgeTest>()
            .name("passive-mob-age-filter")
            .description("Determines the age of passive mobs to target (animals, villagers).")
            .defaultValue(EntityAgeTest.Adult)
            .build()
    );
    private final Setting<EntityAgeTest> hostileMobAgeFilter = sgFilter.add(new EnumSetting.Builder<EntityAgeTest>()
            .name("hostile-mob-age-filter")
            .description("Determines the age of hostile mobs to target (zombies, piglins, hoglins, zoglins).")
            .defaultValue(EntityAgeTest.Both)
            .build()
    );
    private final Setting<Boolean> ignoreNamed = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-named")
            .description("Whether or not to aim at mobs with a name.")
            .defaultValue(false)
            .build()
    );
    private final Setting<Boolean> ignorePassive = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-passive")
            .description("Will only aim at sometimes passive mobs if they are targeting you.")
            .defaultValue(true)
            .build()
    );
    private final Setting<Boolean> ignoreTamed = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-tamed")
            .description("Will avoid aiming at mobs you tamed.")
            .defaultValue(false)
            .build()
    );
    private final Setting<Boolean> ignoreCreative = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-creative")
            .description("Will avoid aiming at players in creative mode.")
            .defaultValue(true)
            .build()
    );
    private final Setting<Boolean> ignoreFriends = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-friends")
            .description("Will avoid aiming at players on your friends list.")
            .defaultValue(true)
            .build()
    );
    private final Setting<Boolean> ignoreShield = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-shield")
            .description("Will avoid aiming at players who are using a shield.")
            .defaultValue(false)
            .build()
    );
    private final Setting<Boolean> useFovRange = sgFilter.add(new BoolSetting.Builder()
            .name("use-fov-range")
            .description("Restrict aiming to entities within the specified FOV.")
            .defaultValue(true)
            .build()
    );
    private final Setting<Double> fovRange = sgFilter.add(new DoubleSetting.Builder()
            .name("fov-range")
            .description("Maximum Field of View (FOV) range for targeting entities.")
            .sliderRange(0, 180)
            .defaultValue(90)
            .visible(useFovRange::get)
            .build()
    );
    private final Setting<Boolean> ignoreWalls = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-walls")
            .description("Allow aiming through walls.")
            .defaultValue(false)
            .build()
    );
    private final Setting<SortPriority> priority = sgFilter.add(new EnumSetting.Builder<SortPriority>()
            .name("priority")
            .description("Sorting method to prioritize targets within range.")
            .defaultValue(SortPriority.ClosestAngle)
            .build()
    );
    private final Setting<OperationMode> itemFilteringMode = sgFilter.add(new EnumSetting.Builder<OperationMode>()
            .name("item-filtering-mode")
            .description("Defines how held items control aimbot activation.")
            .defaultValue(OperationMode.Blacklist)
            .build()
    );
    private final Setting<List<Item>> itemBlacklist = sgFilter.add(new ItemListSetting.Builder()
            .name("item-blacklist")
            .description("Aimbot will NOT activate when holding these items.")
            .defaultValue(Items.COBWEB)
            .visible(() -> itemFilteringMode.get() == OperationMode.Blacklist)
            .build()
    );
    private final Setting<List<Item>> itemWhitelist = sgFilter.add(new ItemListSetting.Builder()
            .name("item-whitelist")
            .description("Aimbot only activates when holding one of these items.")
            .defaultValue(Items.BOW, Items.CROSSBOW, Items.TRIDENT)
            .visible(() -> itemFilteringMode.get() == OperationMode.Whitelist)
            .build()
    );

    public final Setting<Double> targetMovementPrediction = sgAim.add(new DoubleSetting.Builder()
            .name("target-movement-prediction")
            .description("Amount to predict the target's movement when aiming.")
            .min(0)
            .sliderMax(20)
            .defaultValue(0)
            .build()
    );
    private final Setting<AimAxes> aimAxes = sgAim.add(new EnumSetting.Builder<AimAxes>()
            .name("aim-axes")
            .description("Which rotational axes to adjust when aiming.")
            .defaultValue(AimAxes.Both)
            .build()
    );
    private final Setting<Target> bodyTarget = sgAim.add(new EnumSetting.Builder<Target>()
            .name("aim-target")
            .description("Part of the target entity's body to aim at.")
            .defaultValue(Target.Head)
            .build()
    );
    private final Setting<Boolean> instantYaw = sgAim.add(new BoolSetting.Builder()
            .name("instant-yaw")
            .description("Aim horizontally (yaw) at the target entity instantly.")
            .defaultValue(false)
            .build()
    );
    private final Setting<Boolean> instantPitch = sgAim.add(new BoolSetting.Builder()
            .name("instant-pitch")
            .description("Aim vertically (pitch) at the target entity instantly.")
            .defaultValue(false)
            .build()
    );
    private final Setting<Boolean> syncYawWithCooldown = sgAim.add(new BoolSetting.Builder()
            .name("sync-yaw-with-cooldown")
            .description("Synchronize yaw aim speed with attack cooldown progress.")
            .defaultValue(false)
            .visible(() -> !instantYaw.get())
            .build()
    );
    private final Setting<Boolean> syncPitchWithCooldown = sgAim.add(new BoolSetting.Builder()
            .name("sync-pitch-with-cooldown")
            .description("Synchronize pitch aim speed with attack cooldown progress.")
            .defaultValue(false)
            .visible(() -> !instantPitch.get())
            .build()
    );
    private final Setting<Double> speedYaw = sgAim.add(new DoubleSetting.Builder()
            .name("speed-yaw")
            .description("Speed at which to adjust horizontal (yaw) aim.")
            .min(0)
            .defaultValue(1)
            .sliderRange(0.1, 10)
            .visible(() -> !instantYaw.get())
            .build()
    );
    private final Setting<Double> speedPitch = sgAim.add(new DoubleSetting.Builder()
            .name("speed-pitch")
            .description("Speed at which to adjust vertical (pitch) aim.")
            .min(0)
            .defaultValue(1)
            .sliderRange(0.1, 10)
            .visible(() -> !instantPitch.get())
            .build()
    );
    private final Setting<Boolean> fallCritBoost = sgAim.add(new BoolSetting.Builder()
            .name("fall-crit-boost")
            .description("Aligns aim more aggressively while falling to avoid missing critical hits.")
            .defaultValue(true)
            .build()
    );
    private final Setting<Boolean> requireZKillauraOnFall = sgAim.add(new BoolSetting.Builder()
            .name("require-zkillaura-on-fall")
            .description("Only activates fall-crit-boost when ZKillaura is active with on-fall enabled.")
            .defaultValue(true)
            .visible(fallCritBoost::get)
            .build()
    );
    private final Setting<Double> fallAlignMultiplier = sgAim.add(new DoubleSetting.Builder()
            .name("fall-align-multiplier")
            .description("Multiplier applied to yaw and pitch alignment speed during fall crit windows.")
            .defaultValue(2.5)
            .min(1.0)
            .sliderRange(1.0, 10.0)
            .visible(fallCritBoost::get)
            .build()
    );
    private final Setting<Double> fallSnapThreshold = sgAim.add(new DoubleSetting.Builder()
            .name("fall-snap-threshold")
            .description("Instantly aligns when past ZKillaura's on-fall threshold and error is within this many degrees (0 disables snapping).")
            .defaultValue(0.0)
            .min(0.0)
            .sliderRange(0.0, 15.0)
            .visible(fallCritBoost::get)
            .build()
    );

    private final Setting<AimMode> aimMode = sgTraining.add(new EnumSetting.Builder<AimMode>()
            .name("aim-mode")
            .description("Standard uses manual settings, Train passively learns from your gameplay, Trained aims using the learned model.")
            .defaultValue(AimMode.Standard)
            .build()
    );
    private final Setting<Double> learningRate = sgTraining.add(new DoubleSetting.Builder()
            .name("learning-rate")
            .description("EMA learning rate for long-horizon training. Lower values retain a longer history.")
            .defaultValue(0.005)
            .min(0.0005)
            .sliderRange(0.0005, 0.05)
            .visible(() -> aimMode.get() == AimMode.Train)
            .build()
    );
    private final Setting<Integer> minSamplesPerBin = sgTraining.add(new IntSetting.Builder()
            .name("min-samples-per-bin")
            .description("Samples per angular error bin needed for full model confidence.")
            .defaultValue(40)
            .min(10)
            .sliderRange(10, 500)
            .build()
    );
    private final Setting<Double> trainedHumanization = sgTraining.add(new DoubleSetting.Builder()
            .name("trained-humanization")
            .description("Scales subtle residual variance learned from your gameplay when in Trained mode.")
            .defaultValue(0.0)
            .min(0.0)
            .sliderMax(1.0)
            .visible(() -> aimMode.get() == AimMode.Trained)
            .build()
    );
    private final Setting<Boolean> autoLogMetrics = sgTraining.add(new BoolSetting.Builder()
            .name("auto-log-metrics")
            .description("Logs a metrics summary to chat at each long-horizon checkpoint (" + AimTrainingModel.CHECKPOINT_INTERVAL + " samples).")
            .defaultValue(false)
            .visible(() -> aimMode.get() == AimMode.Train)
            .build()
    );

    private final List<AimTrajectory> trajectories = new ArrayList<>();
    private final AimTrainingModel trainingModel = new AimTrainingModel();
    private final Random random = new Random();

    private boolean hasPrevRotation = false;
    private float prevYaw = 0f;
    private float prevPitch = 0f;

    public ZAimbot() {
        super(Meteorist.CATEGORY, "z-aimbot", "Smart aimbot that takes many settings into account when targeting.");
    }

    @Override
    public void onActivate() {
        hasPrevRotation = false;
    }

    @Override
    public String getInfoString() {
        return switch (aimMode.get()) {
            case Standard -> null;
            case Train -> String.format(Locale.ROOT, "TRAIN %s | %.0f%%",
                    formatCompactCount(trainingModel.getSampleCount()),
                    trainingModel.getConfidencePercent(minSamplesPerBin.get()));
            case Trained -> String.format(Locale.ROOT, "AI %.0f%%",
                    trainingModel.getConfidencePercent(minSamplesPerBin.get()));
        };
    }

    private static String formatCompactCount(long count) {
        if (count >= 1_000_000) return String.format(Locale.ROOT, "%.1fM", count / 1_000_000.0);
        if (count >= 1_000) return String.format(Locale.ROOT, "%.1fk", count / 1_000.0);
        return Long.toString(count);
    }

    @Override
    public CompoundTag toTag() {
        CompoundTag tag = super.toTag();

        ListTag list = new ListTag();
        for (AimTrajectory trajectory : trajectories) {
            CompoundTag tTag = new CompoundTag();
            tTag.put("trajectory", trajectory.toTag());

            list.add(tTag);
        }

        tag.put("trajectories", list);
        tag.put("aimTraining", trainingModel.toTag());
        return tag;
    }

    @Override
    public Module fromTag(CompoundTag tag) {
        super.fromTag(tag);

        trajectories.clear();
        ListTag list = tag.getListOrEmpty("trajectories");
        for (Tag tagII : list) {
            CompoundTag tagI = (CompoundTag) tagII;

            AimTrajectory trajectory = new AimTrajectory();
            CompoundTag trajectoryTag = (CompoundTag) tagI.get("trajectory");

            if (trajectoryTag != null) trajectory.fromTag(trajectoryTag);

            trajectories.add(trajectory);
        }

        CompoundTag trainingTag = tag.getCompoundOrEmpty("aimTraining");
        if (!trainingTag.isEmpty()) {
            trainingModel.fromTag(trainingTag);
        } else {
            trainingModel.reset();
        }

        return this;
    }

    @Override
    public WWidget getWidget(GuiTheme theme) {
        WVerticalList list = theme.verticalList();
        fillWidget(theme, list);
        return list;
    }

    private void fillWidget(GuiTheme theme, WVerticalList list) {
        list.clear();

        for (AimTrajectory trajectory : trajectories) {
            list.add(theme.settings(trajectory.settings)).expandX();

            WContainer controls = list.add(theme.horizontalList()).widget();

            if (trajectories.size() > 1) {
                WContainer moveContainer = controls.add(theme.horizontalList()).expandX().widget();
                int index = trajectories.indexOf(trajectory);

                if (index > 0) {
                    WButton moveUp = moveContainer.add(theme.button(Meteorist.ARROW_UP)).expandX().widget();
                    moveUp.tooltip = "Move trajectory up.";
                    moveUp.action = () -> {
                        trajectories.remove(index);
                        trajectories.add(index - 1, trajectory);
                        fillWidget(theme, list);
                    };
                }

                if (index < trajectories.size() - 1) {
                    WButton moveDown = moveContainer.add(theme.button(Meteorist.ARROW_DOWN)).expandX().widget();
                    moveDown.tooltip = "Move trajectory down.";
                    moveDown.action = () -> {
                        trajectories.remove(index);
                        trajectories.add(index + 1, trajectory);
                        fillWidget(theme, list);
                    };
                }
            }

            WButton copy = controls.add(theme.button(COPY)).widget();
            copy.tooltip = "Duplicate trajectory.";
            copy.action = () -> {
                trajectories.add(trajectories.indexOf(trajectory), trajectory.copy());
                fillWidget(theme, list);
            };

            WMinus remove = controls.add(theme.minus()).widget();
            remove.tooltip = "Remove trajectory.";
            remove.action = () -> {
                trajectories.remove(trajectory);
                fillWidget(theme, list);
            };
        }

        if (!trajectories.isEmpty()) list.add(theme.horizontalSeparator()).expandX();

        WContainer controls = list.add(theme.horizontalList()).expandX().widget();

        WButton add = controls.add(theme.button("Add Trajectory")).expandX().widget();
        add.action = () -> {
            trajectories.add(new AimTrajectory());
            fillWidget(theme, list);
        };

        WButton removeAll = controls.add(theme.button("Remove All Trajectories")).expandX().widget();
        removeAll.action = () -> {
            trajectories.clear();
            fillWidget(theme, list);
        };

        list.add(theme.horizontalSeparator()).expandX();
        addTrainingMetricsWidget(theme, list);

        MeteoristConfigManager.configManager(theme, list, this);
    }

    private void addTrainingMetricsWidget(GuiTheme theme, WVerticalList list) {
        var section = list.add(theme.section("Aim Training Metrics", true)).expandX().widget();
        WTable summary = section.add(theme.table()).expandX().widget();

        addMetricRow(theme, summary, "Mode", aimMode.get().name());
        addMetricRow(theme, summary, "Samples / Time",
                trainingModel.getSampleCount() + " (" + trainingModel.getFormattedDuration() + ")");
        addMetricRow(theme, summary, "Model Confidence",
                String.format(Locale.ROOT, "%.1f%%", trainingModel.getConfidencePercent(minSamplesPerBin.get())));
        addMetricRow(theme, summary, "Player Aim MAE / RMSE",
                String.format(Locale.ROOT, "%.2f° / %.2f°", trainingModel.getPlayerCombinedMae(), trainingModel.getPlayerRmse()));
        addMetricRow(theme, summary, "Yaw / Pitch MAE",
                String.format(Locale.ROOT, "%.2f° / %.2f°", trainingModel.getPlayerYawMae(), trainingModel.getPlayerPitchMae()));
        addMetricRow(theme, summary, "Tracking Acc (<=2.5° / <=5°)",
                String.format(Locale.ROOT, "%.1f%% / %.1f%%", trainingModel.getTrackingAccuracyTight(), trainingModel.getTrackingAccuracyLoose()));
        addMetricRow(theme, summary, "Model Fidelity (Dir Match)",
                String.format(Locale.ROOT, "%.1f%%", trainingModel.getDirectionFidelity()));
        addMetricRow(theme, summary, "Model Delta MAE / RMSE",
                String.format(Locale.ROOT, "%.2f° / %.2f°", trainingModel.getModelDeltaMae(), trainingModel.getModelDeltaRmse()));
        addMetricRow(theme, summary, "Learned Aim Height",
                String.format(Locale.ROOT, "%.1f%%", trainingModel.getAimHeightRatio() * 100.0));
        addMetricRow(theme, summary, "Learned Lead Factor",
                String.format(Locale.ROOT, "%.2f ticks", trainingModel.getPredictionFactor()));
        addMetricRow(theme, summary, "Mean Gain (Yaw / Pitch)",
                String.format(Locale.ROOT, "%.3f / %.3f", trainingModel.getMeanYawGain(), trainingModel.getMeanPitchGain()));
        addMetricRow(theme, summary, "Residual Std (Yaw / Pitch)",
                String.format(Locale.ROOT, "%.2f° / %.2f°", trainingModel.getYawResidualStd(), trainingModel.getPitchResidualStd()));
        addMetricRow(theme, summary, "Long-Horizon Trend", trainingModel.getLongHorizonTrendSummary());

        WTable binsTable = section.add(theme.table()).expandX().widget();
        binsTable.add(theme.label("Error Bin")).expandX();
        binsTable.add(theme.label("Samples")).expandX();
        binsTable.add(theme.label("Yaw Gain")).expandX();
        binsTable.add(theme.label("Pitch Gain")).expandX();
        binsTable.row();

        for (int i = 0; i < AimTrainingModel.BIN_COUNT; i++) {
            binsTable.add(theme.label(AimTrainingModel.formatBinLabel(i))).expandX();
            binsTable.add(theme.label(Long.toString(trainingModel.getBinCount(i)))).expandX();
            binsTable.add(theme.label(String.format(Locale.ROOT, "%.3f", trainingModel.getYawGain(i)))).expandX();
            binsTable.add(theme.label(String.format(Locale.ROOT, "%.3f", trainingModel.getPitchGain(i)))).expandX();
            binsTable.row();
        }

        WContainer btnRow = section.add(theme.horizontalList()).expandX().widget();
        WButton refresh = btnRow.add(theme.button("Refresh")).expandX().widget();
        refresh.action = () -> fillWidget(theme, list);

        WButton print = btnRow.add(theme.button("Print to Chat")).expandX().widget();
        print.action = this::logTrainingMetrics;

        WButton reset = btnRow.add(theme.button("Reset Training")).expandX().widget();
        reset.action = () -> {
            trainingModel.reset();
            hasPrevRotation = false;
            fillWidget(theme, list);
        };
    }

    private void addMetricRow(GuiTheme theme, WTable table, String name, String value) {
        table.add(theme.label(name).color(theme.textSecondaryColor())).expandX();
        table.add(theme.label(value));
        table.row();
    }

    private void logTrainingMetrics() {
        info("Training [%s]: %d samples (%s) | Conf: %.1f%% | Player MAE: %.2f° (RMSE %.2f°) | Acc <=5°: %.1f%% | Fidelity: %.1f%% | Delta MAE: %.2f° | Trend: %s",
                aimMode.get().name(),
                trainingModel.getSampleCount(),
                trainingModel.getFormattedDuration(),
                trainingModel.getConfidencePercent(minSamplesPerBin.get()),
                trainingModel.getPlayerCombinedMae(),
                trainingModel.getPlayerRmse(),
                trainingModel.getTrackingAccuracyLoose(),
                trainingModel.getDirectionFidelity(),
                trainingModel.getModelDeltaMae(),
                trainingModel.getLongHorizonTrendSummary()
        );
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        if (aimMode.get() != AimMode.Train) {
            hasPrevRotation = false;
            return;
        }

        float currYaw = mc.player.getYRot();
        float currPitch = mc.player.getXRot();

        if (!hasPrevRotation) {
            prevYaw = currYaw;
            prevPitch = currPitch;
            hasPrevRotation = true;
            return;
        }

        Item heldItem = mc.player.getMainHandItem().getItem();
        boolean itemAllowed = itemFilteringMode.get() == OperationMode.Blacklist
                ? !itemBlacklist.get().contains(heldItem)
                : itemWhitelist.get().contains(heldItem);

        Entity target = itemAllowed ? TargetUtils.get(this::entityCheck, priority.get()) : null;
        if (target != null) {
            double targetYaw = Rotations.getYaw(target);
            double targetPitch = Rotations.getPitch(target, bodyTarget.get());

            double yawError = Mth.wrapDegrees(targetYaw - prevYaw);
            double pitchError = Mth.wrapDegrees(targetPitch - prevPitch);
            double actualDYaw = Mth.wrapDegrees(currYaw - prevYaw);
            double actualDPitch = Mth.wrapDegrees(currPitch - prevPitch);

            // Estimate vertical hitbox height ratio where the player's pitch intersects the target
            double observedHeightRatio = estimateAimHeightRatio(mc.player, target, currPitch);

            // Estimate instantaneous movement lead ticks when target is moving horizontally
            double estimatedLead = estimateLeadTicks(mc.player, target, currYaw);

            // Weight ticks where the player is actively attacking higher
            double weight = mc.options.keyAttack.isDown() ? 2.5 : 1.0;

            AimTrainingModel.Checkpoint cp = trainingModel.recordSample(
                    yawError,
                    pitchError,
                    actualDYaw,
                    actualDPitch,
                    observedHeightRatio,
                    estimatedLead,
                    weight,
                    learningRate.get()
            );

            if (cp != null && autoLogMetrics.get()) {
                info("Checkpoint %d samples | MAE %.2f° | Acc <=5°: %.1f%% | Fidelity: %.1f%% | Trend: %s",
                        cp.samples(),
                        cp.playerMae(),
                        cp.trackingAccLoose(),
                        cp.fidelity(),
                        trainingModel.getLongHorizonTrendSummary()
                );
            }
        }

        prevYaw = currYaw;
        prevPitch = currPitch;
    }

    private double estimateAimHeightRatio(LivingEntity player, Entity target, float pitchDeg) {
        Vec3 eye = player.getEyePosition();
        double dx = target.getX() - eye.x;
        double dz = target.getZ() - eye.z;
        double hDist = Math.hypot(dx, dz);
        if (hDist < 0.05) return Double.NaN;

        double aimY = eye.y - Math.tan(Math.toRadians(pitchDeg)) * hDist;
        double height = target.getBoundingBox().getYsize();
        if (height <= 0.01) return Double.NaN;

        return (aimY - target.getY()) / height;
    }

    private double estimateLeadTicks(LivingEntity player, Entity target, float yawDeg) {
        Vec3 vel = target.getDeltaMovement();
        double hSpeed = Math.hypot(vel.x, vel.z);
        if (hSpeed < 0.03) return Double.NaN;

        Vec3 eye = player.getEyePosition();
        double toTargetX = target.getX() - eye.x;
        double toTargetZ = target.getZ() - eye.z;
        double dist = Math.hypot(toTargetX, toTargetZ);
        if (dist < 0.5) return Double.NaN;

        double lookYawRad = Math.toRadians(-yawDeg);
        double lookX = Math.sin(lookYawRad);
        double lookZ = Math.cos(lookYawRad);

        // Intersect horizontal look ray with a plane through the target perpendicular to the target direction
        double dot = lookX * (toTargetX / dist) + lookZ * (toTargetZ / dist);
        if (dot <= 0.1) return Double.NaN;

        double rayScale = dist / dot;
        double hitX = eye.x + lookX * rayScale;
        double hitZ = eye.z + lookZ * rayScale;

        double offsetX = hitX - target.getX();
        double offsetZ = hitZ - target.getZ();
        double leadDist = (offsetX * vel.x + offsetZ * vel.z) / hSpeed;
        double ticks = leadDist / hSpeed;
        return ticks >= 0.0 && ticks <= 20.0 ? ticks : Double.NaN;
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.level == null) return;
        if (aimMode.get() == AimMode.Train) return;

        Entity target = TargetUtils.get(this::entityCheck, priority.get());

        Item heldItem = mc.player.getMainHandItem().getItem();

        if (itemFilteringMode.get() == OperationMode.Blacklist
                ? itemBlacklist.get().contains(heldItem)
                : !itemWhitelist.get().contains(heldItem)) return;

        if (target == null) return;
        aim(mc.player, target);
    }

    private boolean entityCheck(Entity entity) {
        if (entity == mc.player || entity == mc.getCameraEntity()) return false;
        if (!entity.isAlive()) return false;
        if (entity instanceof LivingEntity livingEntity && livingEntity.isDeadOrDying()) return false;
        if (!PlayerUtils.isWithin(entity, range.get())) return false;
        if (!entities.get().contains(entity.getType())) return false;
        if (ignoreNamed.get() && entity.hasCustomName()) return false;

        if (ignoreTamed.get()
                && entity instanceof OwnableEntity ownable
                && Objects.equals(ownable.getOwner(), mc.player)) {
            return false;
        }

        if (ignorePassive.get() && isPassive(entity)) return false;

        if (entity instanceof Player player) {
            if (ignoreCreative.get() && player.isCreative()) return false;
            if (ignoreFriends.get() && !Friends.get().shouldAttack(player)) return false;
            if (ignoreShield.get() && player.isBlocking()) return false;
        }

        if (entity instanceof LivingEntity livingEntity) {
            // Hostile mobs with baby variants (zombies, piglins, hoglins, zoglins)
            if (entity instanceof Zombie || entity instanceof Piglin
                    || entity instanceof Hoglin || entity instanceof Zoglin) {
                return hostileMobAgeFilter.get().test(livingEntity);
            }
            // Passive mobs with baby variants (animals, villagers)
            if (entity instanceof AgeableMob && (!(entity instanceof Frog || entity instanceof Parrot))) {
                return passiveMobAgeFilter.get().test(livingEntity);
            }
        }

        if (useFovRange.get() && calculateFov(mc.player, entity) > fovRange.get()) return false;
        return ignoreWalls.get() || PlayerUtils.canSeeEntity(entity);
    }

    private boolean isPassive(Entity entity) {
        return switch (entity) {
            case Enderman enderman -> !enderman.isCreepy();
            case ZombifiedPiglin piglin -> !piglin.isAggressive();
            case Wolf wolf -> !wolf.isAggressive();
            default -> false;
        };
    }

    private void aim(LivingEntity player, Entity target) {
        boolean useTrained = aimMode.get() == AimMode.Trained && trainingModel.getSampleCount() > 0;
        double prediction = useTrained ? trainingModel.getPredictionFactor() : targetMovementPrediction.get();
        Vec3 predictedPos = target.position().add(target.getDeltaMovement().scale(prediction));
        float yaw = (float) Rotations.getYaw(predictedPos);

        float pitch;
        Item usedItem = mc.player.getMainHandItem().getItem();
        AimTrajectory matchingTrajectory = trajectories.stream()
                .filter(t -> t.items.get().contains(usedItem))
                .findFirst()
                .orElse(null);

        if (matchingTrajectory != null) {
            pitch = calculatePitchWithTrajectory(player, target, matchingTrajectory);
        } else if (useTrained) {
            double targetY = predictedPos.y + target.getBoundingBox().getYsize() * trainingModel.getAimHeightRatio();
            Vec3 aimPoint = new Vec3(predictedPos.x, targetY, predictedPos.z);
            pitch = (float) Rotations.getPitch(aimPoint);
        } else {
            pitch = (float) Rotations.getPitch(target, bodyTarget.get());
        }

        float yawDifference = Mth.wrapDegrees(yaw - player.getYRot());
        float pitchDifference = Mth.wrapDegrees(pitch - player.getXRot());

        boolean isFalling = player.fallDistance > 0.0
                && !player.onGround()
                && !player.onClimbable()
                && !player.isInWater()
                && !player.isPassenger();
        boolean fallBoostActive = false;
        boolean pastOnFallThreshold = false;
        if (fallCritBoost.get() && isFalling) {
            ZKillaura killaura = Modules.get().get(ZKillaura.class);
            boolean onFallOk = !requireZKillauraOnFall.get() || (killaura != null && killaura.isUsingOnFall());
            if (onFallOk) {
                fallBoostActive = true;
                float threshold = (killaura != null && killaura.isUsingOnFall())
                        ? killaura.getCurrentOnFallThreshold()
                        : 0.0f;
                pastOnFallThreshold = player.fallDistance > threshold;
            }
        }
        double alignMultiplier = fallBoostActive ? fallAlignMultiplier.get() : 1.0;
        double snapThreshold = (fallBoostActive && pastOnFallThreshold) ? fallSnapThreshold.get() : 0.0;

        if (instantYaw.get() || (snapThreshold > 0.0 && Math.abs(yawDifference) <= snapThreshold)) {
            if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyYaw) player.setYRot(yaw);
        } else if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyYaw) {
            float cooldownProgress = syncYawWithCooldown.get() ? mc.player.getAttackStrengthScale(0) : 1;
            float yawSpeedFactor = speedYaw.get().floatValue() / 10;
            if (useTrained) {
                double step = trainingModel.predictYawStep(yawDifference, yawSpeedFactor, minSamplesPerBin.get()) * alignMultiplier;
                step = clampStepToTarget(step, yawDifference);
                double jitter = (!fallBoostActive && trainedHumanization.get() > 0)
                        ? random.nextGaussian() * trainingModel.getYawResidualStd() * trainedHumanization.get() * 0.25
                        : 0.0;
                player.setYRot(player.getYRot() + (float) (step * cooldownProgress + jitter));
            } else {
                double step = clampStepToTarget(yawDifference * cooldownProgress * yawSpeedFactor * alignMultiplier, yawDifference);
                player.setYRot(player.getYRot() + (float) step);
            }
        }

        if (instantPitch.get() || (snapThreshold > 0.0 && Math.abs(pitchDifference) <= snapThreshold)) {
            if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyPitch) player.setXRot(pitch);
        } else if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyPitch) {
            float cooldownProgress = syncPitchWithCooldown.get() ? mc.player.getAttackStrengthScale(0) : 1;
            float pitchSpeedFactor = speedPitch.get().floatValue() / 10;
            if (useTrained) {
                double step = trainingModel.predictPitchStep(pitchDifference, pitchSpeedFactor, minSamplesPerBin.get()) * alignMultiplier;
                step = clampStepToTarget(step, pitchDifference);
                double jitter = (!fallBoostActive && trainedHumanization.get() > 0)
                        ? random.nextGaussian() * trainingModel.getPitchResidualStd() * trainedHumanization.get() * 0.25
                        : 0.0;
                player.setXRot(Mth.clamp(player.getXRot() + (float) (step * cooldownProgress + jitter), -90f, 90f));
            } else {
                double step = clampStepToTarget(pitchDifference * cooldownProgress * pitchSpeedFactor * alignMultiplier, pitchDifference);
                player.setXRot(Mth.clamp(player.getXRot() + (float) step, -90f, 90f));
            }
        }
    }

    private static double clampStepToTarget(double step, float targetDiff) {
        if (Math.abs(step) > Math.abs(targetDiff)) {
            return targetDiff;
        }
        return step;
    }

    /// @see BowAimbot
    private float calculatePitchWithTrajectory(LivingEntity player, Entity target, AimTrajectory traj) {
        Vec3 playerEye = player.getEyePosition();
        Vec3 targetPos = target.position().add(0, target.getBoundingBox().getYsize() / 2, 0);
        double dx = targetPos.x - playerEye.x;
        double dy = targetPos.y - playerEye.y;
        double dz = targetPos.z - playerEye.z;
        double hDist = Math.sqrt(dx * dx + dz * dz);
        if (hDist == 0) return 0;

        double g = 0.006 * traj.gravity.get();
        double v = traj.velocityScale.get();

        double vSq = v * v;
        double sqrtPart = vSq * vSq - g * (g * hDist * hDist + 2 * dy * vSq);
        if (sqrtPart < 0) return (float) Rotations.getPitch(target, bodyTarget.get());

        double pitchRad = Math.atan((vSq - Math.sqrt(sqrtPart)) / (g * hDist));
        return (float) -Math.toDegrees(pitchRad);
    }

    public enum OperationMode {
        Blacklist,
        Whitelist
    }

    public enum AimAxes {
        Both,
        OnlyYaw,
        OnlyPitch
    }

    public enum AimMode {
        Standard,
        Train,
        Trained
    }
}
