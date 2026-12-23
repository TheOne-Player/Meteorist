package zgoly.meteorist.modules.zaimbot;

import meteordevelopment.meteorclient.utils.misc.ISerializable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Online, long-horizon aim imitation trainer and metrics tracker for {@link ZAimbot}.
 * <p>
 * Records how the player naturally rotates toward targets across binned angular error ranges
 * using exponential moving averages (EMA) and Welford-style online variance tracking, plus
 * periodic checkpoint snapshots to measure long-horizon improvement and model fidelity.
 */
public class AimTrainingModel implements ISerializable<AimTrainingModel> {
    public static final double[] ERROR_BIN_EDGES = {2.0, 5.0, 10.0, 20.0, 45.0};
    public static final int BIN_COUNT = ERROR_BIN_EDGES.length + 1;
    public static final int CHECKPOINT_INTERVAL = 200;
    public static final int MAX_CHECKPOINTS = 24;

    private static final double MIN_ERROR_FOR_GAIN = 0.25;
    private static final double MAX_GAIN = 1.0;

    // Sample & time counters
    private long sampleCount = 0;
    private long activeTicks = 0;
    private long onTargetTightCount = 0;   // <= 2.5 deg combined error
    private long onTargetLooseCount = 0;   // <= 5.0 deg combined error
    private long directionMatchCount = 0;  // model sign matched player delta sign
    private long directionEvalCount = 0;

    // Per-bin response gains (fraction of angular error closed per tick)
    private final double[] yawGain = new double[BIN_COUNT];
    private final double[] pitchGain = new double[BIN_COUNT];
    private final double[] yawGainVar = new double[BIN_COUNT];
    private final double[] pitchGainVar = new double[BIN_COUNT];
    private final long[] binCounts = new long[BIN_COUNT];

    // Learned target preferences
    private double aimHeightRatio = 0.78;     // 0.0 = feet, 1.0 = head top
    private double predictionFactor = 0.0;    // velocity lead multiplier (ticks)

    // Global online error metrics (player aim vs. target)
    private double playerYawMae = 0.0;
    private double playerPitchMae = 0.0;
    private double playerCombinedMae = 0.0;
    private double playerCombinedSqSum = 0.0; // EMA of squared combined error for RMSE

    // Global model imitation metrics (model predicted delta vs. player actual delta)
    private double modelDeltaMae = 0.0;
    private double modelDeltaSqSum = 0.0;

    // Learned player residual variance (for optional humanization in Trained mode)
    private double yawResidualVar = 0.0;
    private double pitchResidualVar = 0.0;

    // Rolling checkpoint history for long-horizon trend tracking
    private final List<Checkpoint> checkpoints = new ArrayList<>();

    public AimTrainingModel() {
        reset();
    }

    public void reset() {
        sampleCount = 0;
        activeTicks = 0;
        onTargetTightCount = 0;
        onTargetLooseCount = 0;
        directionMatchCount = 0;
        directionEvalCount = 0;

        for (int i = 0; i < BIN_COUNT; i++) {
            yawGain[i] = 0.25;
            pitchGain[i] = 0.25;
            yawGainVar[i] = 0.0;
            pitchGainVar[i] = 0.0;
            binCounts[i] = 0;
        }

        aimHeightRatio = 0.78;
        predictionFactor = 0.0;

        playerYawMae = 0.0;
        playerPitchMae = 0.0;
        playerCombinedMae = 0.0;
        playerCombinedSqSum = 0.0;

        modelDeltaMae = 0.0;
        modelDeltaSqSum = 0.0;

        yawResidualVar = 0.0;
        pitchResidualVar = 0.0;

        checkpoints.clear();
    }

    /**
     * Records a single observation tick during {@code Train} mode.
     *
     * @param yawError             wrapped yaw error from player view to target (degrees)
     * @param pitchError           wrapped pitch error from player view to target (degrees)
     * @param actualDYaw           actual player yaw delta this tick (degrees)
     * @param actualDPitch         actual player pitch delta this tick (degrees)
     * @param observedHeightRatio  vertical point on target bbox the player is aiming toward [0..1]
     * @param estimatedLeadTicks   instantaneous lead estimate from target motion (nullable / NaN to skip)
     * @param weight               sample importance multiplier (e.g. higher when landing a hit)
     * @param learningRate         long-horizon EMA learning rate (lower = longer memory)
     * @return a newly recorded {@link Checkpoint} if the checkpoint interval was hit, otherwise {@code null}
     */
    public Checkpoint recordSample(
            double yawError,
            double pitchError,
            double actualDYaw,
            double actualDPitch,
            double observedHeightRatio,
            double estimatedLeadTicks,
            double weight,
            double learningRate
    ) {
        activeTicks++;

        double absYawErr = Math.abs(yawError);
        double absPitchErr = Math.abs(pitchError);
        double combinedErr = Math.hypot(yawError, pitchError);

        // First evaluate current model prediction fidelity BEFORE updating weights (true online eval)
        int yawBin = getBin(absYawErr);
        int pitchBin = getBin(absPitchErr);

        if (sampleCount > 0) {
            double predDYaw = yawError * yawGain[yawBin];
            double predDPitch = pitchError * pitchGain[pitchBin];
            double deltaErr = Math.hypot(actualDYaw - predDYaw, actualDPitch - predDPitch);
            double evalAlpha = Math.max(learningRate, 1.0 / (sampleCount + 1));

            modelDeltaMae = lerp(modelDeltaMae, deltaErr, evalAlpha);
            modelDeltaSqSum = lerp(modelDeltaSqSum, deltaErr * deltaErr, evalAlpha);

            if (absYawErr >= MIN_ERROR_FOR_GAIN && Math.abs(actualDYaw) > 0.05) {
                directionEvalCount++;
                if (Math.signum(predDYaw) == Math.signum(actualDYaw)) directionMatchCount++;
            }
            if (absPitchErr >= MIN_ERROR_FOR_GAIN && Math.abs(actualDPitch) > 0.05) {
                directionEvalCount++;
                if (Math.signum(predDPitch) == Math.signum(actualDPitch)) directionMatchCount++;
            }

            double yawRes = actualDYaw - predDYaw;
            double pitchRes = actualDPitch - predDPitch;
            yawResidualVar = lerp(yawResidualVar, yawRes * yawRes, evalAlpha);
            pitchResidualVar = lerp(pitchResidualVar, pitchRes * pitchRes, evalAlpha);
        }

        // Update global player tracking accuracy
        sampleCount++;
        if (combinedErr <= 2.5) onTargetTightCount++;
        if (combinedErr <= 5.0) onTargetLooseCount++;

        double globalAlpha = Math.max(learningRate, 1.0 / sampleCount);
        playerYawMae = lerp(playerYawMae, absYawErr, globalAlpha);
        playerPitchMae = lerp(playerPitchMae, absPitchErr, globalAlpha);
        playerCombinedMae = lerp(playerCombinedMae, combinedErr, globalAlpha);
        playerCombinedSqSum = lerp(playerCombinedSqSum, combinedErr * combinedErr, globalAlpha);

        // Update per-bin response gains when there is meaningful angular error
        double effectiveLr = Mth.clamp(learningRate * weight, 0.0001, 0.25);
        if (absYawErr >= MIN_ERROR_FOR_GAIN) {
            double observedGain = Mth.clamp(actualDYaw / yawError, -0.25, MAX_GAIN);
            // Bias slightly toward positive corrective motion while preserving full observation
            double clampedGain = Mth.clamp(observedGain, 0.0, MAX_GAIN);
            double binAlpha = Math.max(effectiveLr, 1.0 / (binCounts[yawBin] + 2));
            double prev = yawGain[yawBin];
            yawGain[yawBin] = lerp(prev, clampedGain, binAlpha);
            double diff = clampedGain - yawGain[yawBin];
            yawGainVar[yawBin] = lerp(yawGainVar[yawBin], diff * diff, binAlpha);
            binCounts[yawBin]++;
        }
        if (absPitchErr >= MIN_ERROR_FOR_GAIN) {
            double observedGain = Mth.clamp(actualDPitch / pitchError, -0.25, MAX_GAIN);
            double clampedGain = Mth.clamp(observedGain, 0.0, MAX_GAIN);
            double binAlpha = Math.max(effectiveLr, 1.0 / (binCounts[pitchBin] + 2));
            double prev = pitchGain[pitchBin];
            pitchGain[pitchBin] = lerp(prev, clampedGain, binAlpha);
            double diff = clampedGain - pitchGain[pitchBin];
            pitchGainVar[pitchBin] = lerp(pitchGainVar[pitchBin], diff * diff, binAlpha);
        }

        // Update learned vertical aim height preference when crosshair is reasonably close
        if (absYawErr <= 12.0 && !Double.isNaN(observedHeightRatio)) {
            double clampedRatio = Mth.clamp(observedHeightRatio, 0.05, 0.95);
            aimHeightRatio = lerp(aimHeightRatio, clampedRatio, Math.max(effectiveLr, 1.0 / (sampleCount + 1)));
        }

        // Update learned movement prediction factor when target is moving noticeably
        if (!Double.isNaN(estimatedLeadTicks) && !Double.isInfinite(estimatedLeadTicks)) {
            double clampedLead = Mth.clamp(estimatedLeadTicks, 0.0, 20.0);
            predictionFactor = lerp(predictionFactor, clampedLead, Math.max(effectiveLr * 0.5, 1.0 / (sampleCount + 5)));
        }

        // Record periodic long-horizon checkpoint
        if (sampleCount % CHECKPOINT_INTERVAL == 0) {
            Checkpoint cp = new Checkpoint(
                    sampleCount,
                    System.currentTimeMillis(),
                    playerCombinedMae,
                    getPlayerRmse(),
                    modelDeltaMae,
                    getDirectionFidelity(),
                    getTrackingAccuracyLoose()
            );
            checkpoints.add(cp);
            while (checkpoints.size() > MAX_CHECKPOINTS) {
                checkpoints.removeFirst();
            }
            return cp;
        }

        return null;
    }

    /**
     * Predicts the yaw adjustment (degrees) for the current tick error using the learned curve.
     */
    public double predictYawStep(double yawError, double fallbackSpeedFactor, int minSamples) {
        int bin = getBin(Math.abs(yawError));
        double blend = Mth.clamp((double) binCounts[bin] / Math.max(1, minSamples), 0.0, 1.0);
        double gain = lerp(fallbackSpeedFactor, yawGain[bin], blend);
        return yawError * Mth.clamp(gain, 0.0, MAX_GAIN);
    }

    /**
     * Predicts the pitch adjustment (degrees) for the current tick error using the learned curve.
     */
    public double predictPitchStep(double pitchError, double fallbackSpeedFactor, int minSamples) {
        int bin = getBin(Math.abs(pitchError));
        double blend = Mth.clamp((double) binCounts[bin] / Math.max(1, minSamples), 0.0, 1.0);
        double gain = lerp(fallbackSpeedFactor, pitchGain[bin], blend);
        return pitchError * Mth.clamp(gain, 0.0, MAX_GAIN);
    }

    public int getBin(double absErrorDeg) {
        for (int i = 0; i < ERROR_BIN_EDGES.length; i++) {
            if (absErrorDeg < ERROR_BIN_EDGES[i]) return i;
        }
        return ERROR_BIN_EDGES.length;
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    // --- Getters & Derived Performance Metrics ---

    public long getSampleCount() {
        return sampleCount;
    }

    public long getActiveTicks() {
        return activeTicks;
    }

    public double getAimHeightRatio() {
        return aimHeightRatio;
    }

    public double getPredictionFactor() {
        return predictionFactor;
    }

    public double getPlayerYawMae() {
        return playerYawMae;
    }

    public double getPlayerPitchMae() {
        return playerPitchMae;
    }

    public double getPlayerCombinedMae() {
        return playerCombinedMae;
    }

    public double getPlayerRmse() {
        return Math.sqrt(Math.max(0.0, playerCombinedSqSum));
    }

    public double getModelDeltaMae() {
        return modelDeltaMae;
    }

    public double getModelDeltaRmse() {
        return Math.sqrt(Math.max(0.0, modelDeltaSqSum));
    }

    public double getYawResidualStd() {
        return Math.sqrt(Math.max(0.0, yawResidualVar));
    }

    public double getPitchResidualStd() {
        return Math.sqrt(Math.max(0.0, pitchResidualVar));
    }

    public double getTrackingAccuracyTight() {
        return sampleCount == 0 ? 0.0 : (onTargetTightCount * 100.0) / sampleCount;
    }

    public double getTrackingAccuracyLoose() {
        return sampleCount == 0 ? 0.0 : (onTargetLooseCount * 100.0) / sampleCount;
    }

    public double getDirectionFidelity() {
        return directionEvalCount == 0 ? 0.0 : (directionMatchCount * 100.0) / directionEvalCount;
    }

    public double getMeanYawGain() {
        return weightedMeanGain(yawGain);
    }

    public double getMeanPitchGain() {
        return weightedMeanGain(pitchGain);
    }

    private double weightedMeanGain(double[] gains) {
        double sum = 0.0;
        long total = 0;
        for (int i = 0; i < BIN_COUNT; i++) {
            sum += gains[i] * binCounts[i];
            total += binCounts[i];
        }
        return total == 0 ? 0.25 : sum / total;
    }

    /**
     * Coverage-based training confidence in [0..100]%.
     */
    public double getConfidencePercent(int minSamplesPerBin) {
        double target = Math.max(1, minSamplesPerBin);
        double total = 0.0;
        for (int i = 0; i < BIN_COUNT; i++) {
            total += Math.min(1.0, binCounts[i] / target);
        }
        return (total / BIN_COUNT) * 100.0;
    }

    public long getBinCount(int bin) {
        return binCounts[bin];
    }

    public double getYawGain(int bin) {
        return yawGain[bin];
    }

    public double getPitchGain(int bin) {
        return pitchGain[bin];
    }

    public List<Checkpoint> getCheckpoints() {
        return checkpoints;
    }

    public String getFormattedDuration() {
        long seconds = activeTicks / 20;
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;
        if (hours > 0) return String.format(Locale.ROOT, "%dh %02dm %02ds", hours, minutes, secs);
        return String.format(Locale.ROOT, "%02dm %02ds", minutes, secs);
    }

    public String getLongHorizonTrendSummary() {
        if (checkpoints.size() < 2) {
            return "Need " + (2 - checkpoints.size()) + " more checkpoint(s) (" + CHECKPOINT_INTERVAL + " samples/ea)";
        }
        Checkpoint first = checkpoints.getFirst();
        Checkpoint last = checkpoints.getLast();
        double maeDelta = last.playerMae - first.playerMae;
        double fidelityDelta = last.fidelity - first.fidelity;
        return String.format(Locale.ROOT, "MAE %+.2f° | Fidelity %+.1f%% (%d ckpts)", maeDelta, fidelityDelta, checkpoints.size());
    }

    public static String formatBinLabel(int bin) {
        if (bin == 0) return "0-2°";
        if (bin == BIN_COUNT - 1) return "45°+";
        return String.format(Locale.ROOT, "%.0f-%.0f°", ERROR_BIN_EDGES[bin - 1], ERROR_BIN_EDGES[bin]);
    }

    // --- NBT Persistence ---

    @Override
    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putLong("sampleCount", sampleCount);
        tag.putLong("activeTicks", activeTicks);
        tag.putLong("onTargetTightCount", onTargetTightCount);
        tag.putLong("onTargetLooseCount", onTargetLooseCount);
        tag.putLong("directionMatchCount", directionMatchCount);
        tag.putLong("directionEvalCount", directionEvalCount);

        tag.putDouble("aimHeightRatio", aimHeightRatio);
        tag.putDouble("predictionFactor", predictionFactor);

        tag.putDouble("playerYawMae", playerYawMae);
        tag.putDouble("playerPitchMae", playerPitchMae);
        tag.putDouble("playerCombinedMae", playerCombinedMae);
        tag.putDouble("playerCombinedSqSum", playerCombinedSqSum);

        tag.putDouble("modelDeltaMae", modelDeltaMae);
        tag.putDouble("modelDeltaSqSum", modelDeltaSqSum);
        tag.putDouble("yawResidualVar", yawResidualVar);
        tag.putDouble("pitchResidualVar", pitchResidualVar);

        ListTag binsList = new ListTag();
        for (int i = 0; i < BIN_COUNT; i++) {
            CompoundTag bTag = new CompoundTag();
            bTag.putDouble("yawGain", yawGain[i]);
            bTag.putDouble("pitchGain", pitchGain[i]);
            bTag.putDouble("yawGainVar", yawGainVar[i]);
            bTag.putDouble("pitchGainVar", pitchGainVar[i]);
            bTag.putLong("count", binCounts[i]);
            binsList.add(bTag);
        }
        tag.put("bins", binsList);

        ListTag cpList = new ListTag();
        for (Checkpoint cp : checkpoints) {
            cpList.add(cp.toTag());
        }
        tag.put("checkpoints", cpList);

        return tag;
    }

    @Override
    public AimTrainingModel fromTag(CompoundTag tag) {
        sampleCount = tag.getLongOr("sampleCount", 0L);
        activeTicks = tag.getLongOr("activeTicks", 0L);
        onTargetTightCount = tag.getLongOr("onTargetTightCount", 0L);
        onTargetLooseCount = tag.getLongOr("onTargetLooseCount", 0L);
        directionMatchCount = tag.getLongOr("directionMatchCount", 0L);
        directionEvalCount = tag.getLongOr("directionEvalCount", 0L);

        aimHeightRatio = tag.getDoubleOr("aimHeightRatio", 0.78);
        predictionFactor = tag.getDoubleOr("predictionFactor", 0.0);

        playerYawMae = tag.getDoubleOr("playerYawMae", 0.0);
        playerPitchMae = tag.getDoubleOr("playerPitchMae", 0.0);
        playerCombinedMae = tag.getDoubleOr("playerCombinedMae", 0.0);
        playerCombinedSqSum = tag.getDoubleOr("playerCombinedSqSum", 0.0);

        modelDeltaMae = tag.getDoubleOr("modelDeltaMae", 0.0);
        modelDeltaSqSum = tag.getDoubleOr("modelDeltaSqSum", 0.0);
        yawResidualVar = tag.getDoubleOr("yawResidualVar", 0.0);
        pitchResidualVar = tag.getDoubleOr("pitchResidualVar", 0.0);

        ListTag binsList = tag.getListOrEmpty("bins");
        for (int i = 0; i < Math.min(BIN_COUNT, binsList.size()); i++) {
            CompoundTag bTag = (CompoundTag) binsList.get(i);
            yawGain[i] = bTag.getDoubleOr("yawGain", 0.25);
            pitchGain[i] = bTag.getDoubleOr("pitchGain", 0.25);
            yawGainVar[i] = bTag.getDoubleOr("yawGainVar", 0.0);
            pitchGainVar[i] = bTag.getDoubleOr("pitchGainVar", 0.0);
            binCounts[i] = bTag.getLongOr("count", 0L);
        }

        checkpoints.clear();
        ListTag cpList = tag.getListOrEmpty("checkpoints");
        for (Tag t : cpList) {
            if (t instanceof CompoundTag cpTag) {
                checkpoints.add(Checkpoint.fromTag(cpTag));
            }
        }

        return this;
    }

    public record Checkpoint(
            long samples,
            long timestampMs,
            double playerMae,
            double playerRmse,
            double modelDeltaMae,
            double fidelity,
            double trackingAccLoose
    ) {
        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putLong("samples", samples);
            tag.putLong("timestampMs", timestampMs);
            tag.putDouble("playerMae", playerMae);
            tag.putDouble("playerRmse", playerRmse);
            tag.putDouble("modelDeltaMae", modelDeltaMae);
            tag.putDouble("fidelity", fidelity);
            tag.putDouble("trackingAccLoose", trackingAccLoose);
            return tag;
        }

        public static Checkpoint fromTag(CompoundTag tag) {
            return new Checkpoint(
                    tag.getLongOr("samples", 0L),
                    tag.getLongOr("timestampMs", 0L),
                    tag.getDoubleOr("playerMae", 0.0),
                    tag.getDoubleOr("playerRmse", 0.0),
                    tag.getDoubleOr("modelDeltaMae", 0.0),
                    tag.getDoubleOr("fidelity", 0.0),
                    tag.getDoubleOr("trackingAccLoose", 0.0)
            );
        }
    }
}

