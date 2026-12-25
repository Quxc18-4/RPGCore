package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonAction.Type;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;

/**
 * Bộ não AI chạy mỗi 0.5s (10 ticks) cho Chúa Rồng ngoài trời:
 * - Lập lịch bằng Deque 2 đầu (chèn đệm lên đầu, dời xung đột xuống sau).
 * - Đảm bảo không bẻ cổ đổi hệ khi đang sát tâm/sát đất, chống đói ELEMENT_SHIFT,
 *   và hủy hẳn đổi hệ nếu còn dưới 10s trước khi tự bạo Thiên Giáng.
 */
public class DragonBrain {

    private final Deque<DragonAction> queue = new ArrayDeque<>();
    private final Consumer<String> logger;

    private DragonAction current;
    private boolean shiftPending = false;
    private boolean shiftDeferredOnce = false;
    private boolean shiftCancelledForEnd = false;

    public DragonBrain(Consumer<String> logger) {
        this.logger = logger;
    }

    public DragonAction current() {
        return current;
    }

    public boolean isShiftPending() {
        return shiftPending;
    }

    public boolean isShiftLocked() {
        return shiftPending || (current != null && current.type == Type.ELEMENT_SHIFT) || hasQueued(Type.ELEMENT_SHIFT);
    }

    public void tickElapsed() {
        if (current != null) current.elapsedTicks++;
    }

    /**
     * Đánh giá tình huống mỗi 0.5s (10 ticks).
     */
    public void think(int elementTimerTicks, int remainingTicks,
                      double distFromCenter, double heightAboveGround,
                      boolean hasTarget, boolean canSubBa, boolean canSpecial,
                      boolean inFreeOrbit) {
        // Quy tắc 1: Còn < 10s trước kết thúc -> hủy mọi dự định đổi hệ, giữ form hiện tại tới khi tự hủy
        if (remainingTicks < DragonConfig.SHIFT_MIN_REMAINING_TICKS) {
            if (!shiftCancelledForEnd) {
                boolean hadShift = shiftPending || hasQueued(Type.ELEMENT_SHIFT);
                shiftCancelledForEnd = true;
                shiftPending = false;
                shiftDeferredOnce = false;
                queue.removeIf(a -> a.type == Type.ELEMENT_SHIFT);
                if (hadShift) {
                    log("Cancel ELEMENT_SHIFT (rem=" + fmt(remainingTicks / 20.0)
                            + "s < 10.0s) -> stay current form until finisher");
                }
            }
        } else if (!shiftCancelledForEnd
                && elementTimerTicks >= DragonConfig.ROTATION_ACTIVE_TICKS
                && !shiftPending
                && !hasQueued(Type.ELEMENT_SHIFT)
                && (current == null || current.type != Type.ELEMENT_SHIFT)) {
            // Đủ 30s -> xếp lịch đổi hệ bất kể đang có quái hay không
            shiftPending = true;
            shiftDeferredOnce = false;
            queue.addLast(new DragonAction(Type.ELEMENT_SHIFT, 70,
                    DragonConfig.SHIFT_ANIM_TICKS, DragonConfig.SHIFT_ANIM_TICKS,
                    "rotation-30s", false));
            log("Schedule ELEMENT_SHIFT (rem=" + fmt(remainingTicks / 20.0)
                    + "s, r=" + fmt(distFromCenter) + "/" + fmt(DragonConfig.ORBIT_RADIUS)
                    + ", h=" + fmt(heightAboveGround) + ", target=" + hasTarget + ") q=" + DragonAction.formatQueue(queue));
        }

        // Quy tắc 2: Khi đang có ELEMENT_SHIFT chờ xử lý, khóa push thêm chiêu mới để chống đói
        if (!isShiftLocked() && hasTarget && inFreeOrbit) {
            if (canSpecial && !hasQueued(Type.ELEMENT_SKILL)) {
                queue.addFirst(new DragonAction(Type.ELEMENT_SKILL, 60,
                        30, 140, "special", false));
                log("Push ELEMENT_SKILL (rem=" + fmt(remainingTicks / 20.0) + "s) q=" + DragonAction.formatQueue(queue));
            } else if (canSubBa && !hasQueued(Type.SPECIAL_BA) && !hasQueued(Type.ELEMENT_SKILL)) {
                queue.addFirst(new DragonAction(Type.SPECIAL_BA, 50,
                        DragonConfig.SBA_TOTAL_TICKS, DragonConfig.SBA_TOTAL_TICKS + 10, "sub-ba", false));
                log("Push SPECIAL_BA (rem=" + fmt(remainingTicks / 20.0) + "s) q=" + DragonAction.formatQueue(queue));
            }
        }

        // Nếu đang bay WANDER_ORBIT đệm cho đổi hệ mà đã đủ xa biên & cao -> kết thúc sớm đệm
        if (current != null && current.type == Type.WANDER_ORBIT && current.requireOuterOrbit) {
            boolean outerReady = isReadyForShift(distFromCenter, heightAboveGround);
            if (outerReady || current.isExpired()) {
                log("Buffer WANDER_ORBIT done (ready=" + outerReady
                        + ", r=" + fmt(distFromCenter) + ", h=" + fmt(heightAboveGround) + ")");
                current = null;
            }
        }
    }

    /**
     * Lấy hành động kế tiếp khi rồng đang rảnh ở COMBAT_AIR và kiểm tra xung đột với hành động đứng sau.
     */
    public DragonAction popNext(int remainingTicks, double distFromCenter, double heightAboveGround, boolean hasTarget) {
        if (current != null && current.type != Type.WANDER_ORBIT) {
            return null;
        }
        if (current != null && current.type == Type.WANDER_ORBIT && current.requireOuterOrbit) {
            boolean outerReady = isReadyForShift(distFromCenter, heightAboveGround);
            if (!outerReady && !current.isExpired()) {
                return null;
            }
            current = null;
        }

        int guard = 0;
        while (!queue.isEmpty() && guard++ < 8) {
            DragonAction candidate = queue.pollFirst();
            DragonAction nextBehind = queue.peekFirst();

            if (candidate.type == Type.ELEMENT_SHIFT) {
                if (remainingTicks < DragonConfig.SHIFT_MIN_REMAINING_TICKS) {
                    shiftPending = false;
                    shiftDeferredOnce = false;
                    shiftCancelledForEnd = true;
                    log("Pop Conflict: drop ELEMENT_SHIFT (rem=" + fmt(remainingTicks / 20.0) + "s < 10.0s)");
                    continue;
                }
                boolean ready = isReadyForShift(distFromCenter, heightAboveGround);
                // Nếu chưa ra đủ biên và chưa từng hết hạn đệm -> chèn đệm WANDER_ORBIT lên trước
                if (!ready && !shiftDeferredOnce) {
                    shiftDeferredOnce = true;
                    queue.addFirst(candidate);
                    DragonAction buffer = new DragonAction(Type.WANDER_ORBIT, 20,
                            DragonConfig.SHIFT_BUFFER_MIN_TICKS, DragonConfig.SHIFT_BUFFER_MAX_TICKS,
                            "outer-buffer", true);
                    current = buffer;
                    log("Conflict: ELEMENT_SHIFT off-orbit (r=" + fmt(distFromCenter)
                            + "/" + fmt(DragonConfig.ORBIT_RADIUS * DragonConfig.SHIFT_READY_RADIUS_RATIO)
                            + ", h=" + fmt(heightAboveGround)
                            + ") -> Pop: " + buffer.shortLabel() + " -> Next: " + candidate.type.name());
                    return buffer;
                }
                // Đã sẵn sàng (hoặc vừa hoàn tất đệm) -> chạy ELEMENT_SHIFT
                current = candidate;
                log("Pop: " + candidate.shortLabel()
                        + " -> Next: " + (nextBehind != null ? nextBehind.type.name() : "NONE")
                        + " | r=" + fmt(distFromCenter) + "/" + fmt(DragonConfig.ORBIT_RADIUS)
                        + " | h=" + fmt(heightAboveGround)
                        + " | rem=" + fmt(remainingTicks / 20.0) + "s");
                return candidate;
            }

            if (candidate.type == Type.ELEMENT_SKILL || candidate.type == Type.SPECIAL_BA) {
                if (!hasTarget) {
                    log("Drop " + candidate.type.name() + " (no valid target)");
                    continue;
                }
                // Xung đột mềm: chiêu đánh ngay trước ELEMENT_SHIFT
                if (nextBehind != null && nextBehind.type == Type.ELEMENT_SHIFT) {
                    if (remainingTicks < DragonConfig.SHIFT_MIN_REMAINING_TICKS) {
                        queue.pollFirst();
                        shiftPending = false;
                        shiftDeferredOnce = false;
                        shiftCancelledForEnd = true;
                        log("Conflict: " + candidate.type.name() + " vs ELEMENT_SHIFT (rem < 10s) -> cancel shift, run " + candidate.type.name());
                    } else if (!shiftDeferredOnce) {
                        shiftDeferredOnce = true;
                        DragonAction shift = queue.pollFirst();
                        queue.addFirst(shift);
                        queue.addFirst(new DragonAction(Type.WANDER_ORBIT, 20,
                                DragonConfig.SHIFT_BUFFER_MIN_TICKS, DragonConfig.SHIFT_BUFFER_MAX_TICKS,
                                "post-skill-buffer", true));
                        log("Conflict: " + candidate.type.name() + " before ELEMENT_SHIFT -> defer shift behind WANDER_ORBIT buffer");
                    } else {
                        // Chống đói: đã dời 1 lần -> bỏ chiêu thường để đổi hệ
                        log("Conflict (Anti-Starve): drop " + candidate.type.name() + " -> prioritize ELEMENT_SHIFT");
                        continue;
                    }
                }
                current = candidate;
                DragonAction after = queue.peekFirst();
                log("Pop: " + candidate.shortLabel()
                        + " -> Next: " + (after != null ? after.type.name() : "WANDER_ORBIT")
                        + " | r=" + fmt(distFromCenter)
                        + " | rem=" + fmt(remainingTicks / 20.0) + "s");
                return candidate;
            }

            current = candidate;
            return candidate;
        }

        if (current == null) {
            current = new DragonAction(Type.WANDER_ORBIT, 10, 10, 60, "free", false);
        }
        return null;
    }

    public boolean isReadyForShift(double distFromCenter, double heightAboveGround) {
        return distFromCenter >= (DragonConfig.ORBIT_RADIUS * DragonConfig.SHIFT_READY_RADIUS_RATIO)
                && heightAboveGround >= DragonConfig.SHIFT_READY_MIN_HEIGHT;
    }

    public void notifyActionFinished(Type finishedType) {
        if (current != null && current.type == finishedType) {
            current = null;
        }
        if (finishedType == Type.ELEMENT_SHIFT) {
            shiftPending = false;
            shiftDeferredOnce = false;
            queue.removeIf(a -> a.type == Type.ELEMENT_SHIFT);
        }
    }

    public void notifyPlayerOverride(Type overrideType, String reason) {
        queue.removeIf(a -> a.type != Type.ELEMENT_SHIFT);
        current = new DragonAction(overrideType, 90, 0, Integer.MAX_VALUE, reason, false);
        log("Override: " + overrideType.name() + " (" + reason + ") | keptShift=" + hasQueued(Type.ELEMENT_SHIFT));
    }

    public void resumeCombatFromOverride() {
        current = null;
        log("Resume combat from player override | q=" + DragonAction.formatQueue(queue));
    }

    public void forceFinisher() {
        queue.clear();
        shiftPending = false;
        shiftDeferredOnce = false;
        shiftCancelledForEnd = true;
        current = new DragonAction(Type.FINISHER, 100,
                DragonConfig.ASCEND_WARNING_TICKS, DragonConfig.ASCEND_WARNING_TICKS, "finisher", false);
        log("Force FINISHER (queue cleared)");
    }

    public void clear() {
        queue.clear();
        current = null;
        shiftPending = false;
        shiftDeferredOnce = false;
    }

    private boolean hasQueued(Type type) {
        for (DragonAction a : queue) {
            if (a.type == type) return true;
        }
        return false;
    }

    private void log(String msg) {
        if (DragonConfig.DEBUG_AI_LOG && logger != null) {
            logger.accept(msg);
        }
    }

    private static String fmt(double val) {
        return String.format("%.1f", val);
    }
}