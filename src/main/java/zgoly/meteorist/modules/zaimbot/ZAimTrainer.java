package zgoly.meteorist.modules.zaimbot;

import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.containers.WVerticalList;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.renderer.text.TextRenderer;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;
import zgoly.meteorist.modules.ZKillaura;

import java.util.Locale;

/**
 * Dedicated passive aim training module separate from {@link ZAimbot}.
 * <p>
 * Never modifies camera rotations. While active, {@link ZAimbot} automatically pauses so you can
 * train cleanly from natural gameplay with live 2D/3D alignment, timing, and progress visuals.
 */
public class ZAimTrainer extends Module {
    private static final Color COLOR_LOCKED = new Color(80, 255, 120, 220);
    private static final Color COLOR_LOCKED_SIDE = new Color(80, 255, 120, 35);
    private static final Color COLOR_CLOSE = new Color(255, 220, 70, 220);
    private static final Color COLOR_CLOSE_SIDE = new Color(255, 220, 70, 35);
    private static final Color COLOR_OFF = new Color(255, 85, 85, 220);
    private static final Color COLOR_OFF_SIDE = new Color(255, 85, 85, 30);
    private static final Color COLOR_POINT = new Color(80, 200, 255, 240);
    private static final Color COLOR_POINT_SIDE = new Color(80, 200, 255, 80);
    private static final Color COLOR_TEXT_DIM = new Color(185, 195, 205, 255);
    private static final Color COLOR_TEXT_MAIN = new Color(240, 245, 255, 255);
    private static final Color COLOR_ACCENT = new Color(90, 195, 255, 255);
    private static final Color COLOR_CRIT = new Color(255, 170, 50, 255);

    private final SettingGroup sgTraining = settings.createGroup("Training");
    private final SettingGroup sgVisuals = settings.createGroup("Visuals");

    private final Setting<Double> learningRate = sgTraining.add(new DoubleSetting.Builder()
            .name("learning-rate")
            .description("EMA learning rate for long-horizon training. Lower values retain a longer history.")
            .defaultValue(0.005)
            .min(0.0005)
            .sliderRange(0.0005, 0.05)
            .build()
    );
    private final Setting<Boolean> autoLogMetrics = sgTraining.add(new BoolSetting.Builder()
            .name("auto-log-metrics")
            .description("Logs a metrics summary to chat at each long-horizon checkpoint (" + AimTrainingModel.CHECKPOINT_INTERVAL + " samples).")
            .defaultValue(false)
            .build()
    );

    private final Setting<Boolean> showTargetBox = sgVisuals.add(new BoolSetting.Builder()
            .name("show-target-box")
            .description("Highlights the active training target, color-coded by your alignment error.")
            .defaultValue(true)
            .build()
    );
    private final Setting<Boolean> showAimPoint = sgVisuals.add(new BoolSetting.Builder()
            .name("show-aim-point")
            .description("Draws a marker at the learned aim height on the target hitbox.")
            .defaultValue(true)
            .build()
    );
    private final Setting<Boolean> showHudOverlay = sgVisuals.add(new BoolSetting.Builder()
            .name("show-hud-overlay")
            .description("Displays live alignment, timing, and training progress on screen.")
            .defaultValue(true)
            .build()
    );
    private final Setting<Integer> hudX = sgVisuals.add(new IntSetting.Builder()
            .name("hud-x")
            .description("Horizontal screen offset for the training overlay.")
            .defaultValue(10)
            .min(0)
            .sliderRange(0, 1920)
            .visible(showHudOverlay::get)
            .build()
    );
    private final Setting<Integer> hudY = sgVisuals.add(new IntSetting.Builder()
            .name("hud-y")
            .description("Vertical screen offset for the training overlay.")
            .defaultValue(10)
            .min(0)
            .sliderRange(0, 1080)
            .visible(showHudOverlay::get)
            .build()
    );
    private final Setting<Double> hudScale = sgVisuals.add(new DoubleSetting.Builder()
            .name("hud-scale")
            .description("Text scale for the training overlay.")
            .defaultValue(1.0)
            .min(0.5)
            .sliderRange(0.5, 2.0)
            .visible(showHudOverlay::get)
            .build()
    );

    private boolean hasPrevRotation = false;
    private float prevYaw = 0f;
    private float prevPitch = 0f;

    // Live state for visual indicators
    private Entity currentTarget = null;
    private double lastYawError = 0.0;
    private double lastPitchError = 0.0;
    private double lastCombinedError = 0.0;
    private long sessionTicks = 0;
    private long sessionSamples = 0;
    private boolean recordingThisTick = false;

    public ZAimTrainer() {
        super(Meteorist.CATEGORY, "z-aim-trainer", "Passively trains ZAimbot from your gameplay with live alignment and timing visuals. Never moves your aim.");
    }

    @Override
    public void onActivate() {
        hasPrevRotation = false;
        currentTarget = null;
        lastYawError = 0.0;
        lastPitchError = 0.0;
        lastCombinedError = 0.0;
        sessionTicks = 0;
        sessionSamples = 0;
        recordingThisTick = false;
    }

    @Override
    public void onDeactivate() {
        currentTarget = null;
        recordingThisTick = false;
    }

    @Override
    public String getInfoString() {
        ZAimbot aimbot = getAimbot();
        if (aimbot == null) return "NO AIMBOT";
        AimTrainingModel model = aimbot.getTrainingModel();
        return String.format(Locale.ROOT, "%s | %.0f%%",
                ZAimbot.formatCompactCount(model.getSampleCount()),
                model.getConfidencePercent(aimbot.getMinSamplesPerBin()));
    }

    @Override
    public WWidget getWidget(GuiTheme theme) {
        WVerticalList list = theme.verticalList();
        ZAimbot aimbot = getAimbot();
        if (aimbot != null) {
            aimbot.addTrainingMetricsWidget(theme, list, () -> {
                list.clear();
                aimbot.addTrainingMetricsWidget(theme, list, null);
            });
        } else {
            list.add(theme.label("ZAimbot module not found."));
        }
        return list;
    }

    private ZAimbot getAimbot() {
        return Modules.get().get(ZAimbot.class);
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        sessionTicks++;

        ZAimbot aimbot = getAimbot();
        if (aimbot == null) {
            currentTarget = null;
            recordingThisTick = false;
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

        Entity target = aimbot.isItemAllowed() ? TargetUtils.get(aimbot::entityCheck, aimbot.getPriority()) : null;
        currentTarget = target;

        if (target != null) {
            double targetYaw = Rotations.getYaw(target);
            double targetPitch = Rotations.getPitch(target, aimbot.getBodyTarget());

            double yawError = Mth.wrapDegrees(targetYaw - prevYaw);
            double pitchError = Mth.wrapDegrees(targetPitch - prevPitch);
            double actualDYaw = Mth.wrapDegrees(currYaw - prevYaw);
            double actualDPitch = Mth.wrapDegrees(currPitch - prevPitch);

            lastYawError = Mth.wrapDegrees(targetYaw - currYaw);
            lastPitchError = Mth.wrapDegrees(targetPitch - currPitch);
            lastCombinedError = Math.hypot(lastYawError, lastPitchError);
            recordingThisTick = true;

            double observedHeightRatio = estimateAimHeightRatio(mc.player, target, currPitch);
            double estimatedLead = estimateLeadTicks(mc.player, target, currYaw);
            double weight = mc.options.keyAttack.isDown() ? 2.5 : 1.0;

            AimTrainingModel model = aimbot.getTrainingModel();
            AimTrainingModel.Checkpoint cp = model.recordSample(
                    yawError,
                    pitchError,
                    actualDYaw,
                    actualDPitch,
                    observedHeightRatio,
                    estimatedLead,
                    weight,
                    learningRate.get()
            );
            sessionSamples++;

            if (cp != null && autoLogMetrics.get()) {
                info("Checkpoint %d samples | MAE %.2f° | Acc <=5°: %.1f%% | Fidelity: %.1f%% | Trend: %s",
                        cp.samples(),
                        cp.playerMae(),
                        cp.trackingAccLoose(),
                        cp.fidelity(),
                        model.getLongHorizonTrendSummary()
                );
            }
        } else {
            recordingThisTick = false;
        }

        prevYaw = currYaw;
        prevPitch = currPitch;
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.level == null) return;
        if (currentTarget == null || !currentTarget.isAlive()) return;

        ZAimbot aimbot = getAimbot();
        if (aimbot == null) return;

        Color lineColor = getAlignmentColor(lastCombinedError, false);
        Color sideColor = getAlignmentColor(lastCombinedError, true);

        if (showTargetBox.get()) {
            double x = Mth.lerp(event.tickDelta, currentTarget.xo, currentTarget.getX());
            double y = Mth.lerp(event.tickDelta, currentTarget.yo, currentTarget.getY());
            double z = Mth.lerp(event.tickDelta, currentTarget.zo, currentTarget.getZ());
            AABB box = currentTarget.getBoundingBox().move(
                    x - currentTarget.getX(),
                    y - currentTarget.getY(),
                    z - currentTarget.getZ()
            );
            event.renderer.box(box, sideColor, lineColor, ShapeMode.Both, 0);
        }

        if (showAimPoint.get()) {
            double x = Mth.lerp(event.tickDelta, currentTarget.xo, currentTarget.getX());
            double y = Mth.lerp(event.tickDelta, currentTarget.yo, currentTarget.getY());
            double z = Mth.lerp(event.tickDelta, currentTarget.zo, currentTarget.getZ());
            double aimY = y + currentTarget.getBoundingBox().getYsize() * aimbot.getTrainingModel().getAimHeightRatio();
            double r = 0.1;
            AABB pointBox = new AABB(x - r, aimY - r, z - r, x + r, aimY + r, z + r);
            event.renderer.box(pointBox, COLOR_POINT_SIDE, COLOR_POINT, ShapeMode.Both, 0);
        }
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (!showHudOverlay.get() || mc.player == null || mc.level == null) return;
        ZAimbot aimbot = getAimbot();
        if (aimbot == null) return;

        AimTrainingModel model = aimbot.getTrainingModel();
        double scale = hudScale.get();
        double x = hudX.get();
        double y = hudY.get();

        TextRenderer text = TextRenderer.get();
        text.begin(event.graphics, scale);
        double lineH = text.getHeight() + 2 * scale;

        // Header line
        String status = recordingThisTick ? "RECORDING" : "WAITING";
        Color statusColor = recordingThisTick ? COLOR_LOCKED : COLOR_CLOSE;
        y = renderPair(text, x, y, lineH, "[Z-AIM TRAINER] ", status, COLOR_ACCENT, statusColor);

        // Alignment indicator
        if (currentTarget != null) {
            Color alignColor = getAlignmentColor(lastCombinedError, false);
            String alignLabel = lastCombinedError <= 2.5 ? "LOCKED" : (lastCombinedError <= 5.0 ? "CLOSE" : "OFF");
            y = renderPair(text, x, y, lineH,
                    "Alignment: ",
                    String.format(Locale.ROOT, "%s (Y %+.1f° | P %+.1f° | %.1f°)", alignLabel, lastYawError, lastPitchError, lastCombinedError),
                    COLOR_TEXT_DIM, alignColor);

            double dist = mc.player.distanceTo(currentTarget);
            y = renderPair(text, x, y, lineH,
                    "Target: ",
                    String.format(Locale.ROOT, "%s (%.1fm)", currentTarget.getName().getString(), dist),
                    COLOR_TEXT_DIM, COLOR_TEXT_MAIN);
        } else {
            y = renderPair(text, x, y, lineH, "Alignment: ", "No target in filter/FOV", COLOR_TEXT_DIM, COLOR_TEXT_DIM);
        }

        // Timing indicators (Attack cooldown + Fall Crit window)
        float cooldown = mc.player.getAttackStrengthScale(0.0f);
        boolean cdReady = cooldown >= 0.94f;
        String cdText = cdReady ? "READY" : String.format(Locale.ROOT, "%.0f%%", cooldown * 100.0f);

        ZKillaura killaura = Modules.get().get(ZKillaura.class);
        boolean falling = mc.player.fallDistance > 0.0
                && !mc.player.onGround()
                && !mc.player.onClimbable()
                && !mc.player.isInWater()
                && !mc.player.isPassenger();
        float onFallThreshold = (killaura != null && killaura.isUsingOnFall())
                ? killaura.getCurrentOnFallThreshold()
                : 0.0f;
        String critText;
        Color critColor;
        if (falling && mc.player.fallDistance > onFallThreshold) {
            critText = String.format(Locale.ROOT, "CRIT READY (fall %.2f)", mc.player.fallDistance);
            critColor = COLOR_CRIT;
        } else if (falling) {
            critText = String.format(Locale.ROOT, "FALLING %.2f/%.2f", mc.player.fallDistance, onFallThreshold);
            critColor = COLOR_CLOSE;
        } else {
            critText = "GROUND";
            critColor = COLOR_TEXT_DIM;
        }
        y = renderPair(text, x, y, lineH, "Timing: ", "CD " + cdText + " | ", COLOR_TEXT_DIM, cdReady ? COLOR_LOCKED : COLOR_TEXT_MAIN);
        text.render(critText,
                x + text.getWidth("Timing: CD " + cdText + " | "),
                y - lineH,
                critColor,
                true);

        // Session & checkpoint progress
        long inCkpt = model.getSampleCount() % AimTrainingModel.CHECKPOINT_INTERVAL;
        y = renderPair(text, x, y, lineH,
                "Session: ",
                String.format(Locale.ROOT, "%s | +%d samples | Total %s (%d/%d ckpt)",
                        formatTicks(sessionTicks),
                        sessionSamples,
                        ZAimbot.formatCompactCount(model.getSampleCount()),
                        inCkpt,
                        AimTrainingModel.CHECKPOINT_INTERVAL),
                COLOR_TEXT_DIM, COLOR_TEXT_MAIN);

        // Live metrics summary
        renderPair(text, x, y, lineH,
                "Metrics: ",
                String.format(Locale.ROOT, "Conf %.0f%% | Acc %.1f%% | Fidelity %.1f%% | Ht %.0f%% | Lead %.1ft",
                        model.getConfidencePercent(aimbot.getMinSamplesPerBin()),
                        model.getTrackingAccuracyLoose(),
                        model.getDirectionFidelity(),
                        model.getAimHeightRatio() * 100.0,
                        model.getPredictionFactor()),
                COLOR_TEXT_DIM, COLOR_ACCENT);

        text.end();
    }

    private double renderPair(TextRenderer text, double x, double y, double lineH,
                              String label, String value, Color labelColor, Color valueColor) {
        text.render(label, x, y, labelColor, true);
        text.render(value, x + text.getWidth(label), y, valueColor, true);
        return y + lineH;
    }

    private Color getAlignmentColor(double errorDeg, boolean side) {
        if (errorDeg <= 2.5) return side ? COLOR_LOCKED_SIDE : COLOR_LOCKED;
        if (errorDeg <= 5.0) return side ? COLOR_CLOSE_SIDE : COLOR_CLOSE;
        return side ? COLOR_OFF_SIDE : COLOR_OFF;
    }

    private static String formatTicks(long ticks) {
        long seconds = ticks / 20;
        long mins = seconds / 60;
        long secs = seconds % 60;
        return String.format(Locale.ROOT, "%02d:%02d", mins, secs);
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
}

