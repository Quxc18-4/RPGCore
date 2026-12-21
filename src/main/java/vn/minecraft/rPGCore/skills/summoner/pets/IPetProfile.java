package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import vn.minecraft.rPGCore.player.RPGPlayer;

public interface IPetProfile {
    String getId(); // Tương ứng với Pet_Type (VD: "AlphaSpiritWolf")

    // Xác định loại sát thương.
    boolean isMagicDamage();

    // Hệ Phái (Attacker, Swift, Defender, Caster, Vanguard)
    default String getArchetype() { return "None"; }
    // Thuộc Tính (Spirit, Fire, Ice, Wind, Earth, Light)
    default String getElement() { return "None"; }

    // Trả về ID của dạng Dung hợp (Ví dụ Sói -> "AlphaSpiritWolf"). Trả về null nếu không thể dung hợp.
    String getFusionTargetId();

    // Tên hiển thị của dạng Dung hợp (Ví dụ: "Tinh Lang Vương")
    String getFusionTargetName();

    // [MỚI]: Hàm xử lý sự kiện khi chủ nhân Click chuột phải vào Thú
    // Dùng default để không làm lỗi các file Profile cũ (Sói thường, Golem...)
    default void onInteract(Player player, LivingEntity pet, org.bukkit.inventory.ItemStack item) {}

    // [MỚI]: Định nghĩa sát thương gốc (Flat) của từng loại thú
    double getBaseFlatDamage(int level);

    // [MỚI]: Định nghĩa hệ số nhân sức mạnh (Scaling) từ vũ khí chủ
    double getWeaponScaling(int level);

    // Xử lý bơm chỉ số, kích thước, hiệu ứng khi vừa sinh ra
    void onSpawn(Player owner, LivingEntity pet, int skillLevel, double... extraArgs);

    // Tự quản lý kỹ năng khi đánh. Trả về Hệ số Sát thương (Multiplier)
    double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage);

    // Tự quản lý hiệu ứng khi chết (Phát nổ, Sấm sét...)
    void onDeath(Player owner, LivingEntity pet);

    /**
     * Xử lý khi chủ nhân sắp dính đòn chí tử (dùng default để không lỗi các Profile cũ).
     * Trả về TRUE nếu thú đã cứu mạng chủ nhân.
     */
    default boolean onOwnerFatalDamage(Player owner, RPGPlayer rpgOwner, LivingEntity pet,
                                       org.bukkit.event.entity.EntityDamageEvent event) {
        return false;
    }

    /**
     * Dọn dẹp trạng thái tạm thời gắn với thú khi chủ nhân thực sự tử vong.
     */
    default void onOwnerDeath(Player owner, RPGPlayer rpgOwner, LivingEntity pet) {}
    default String getNameColor() {
        return "§f";
    }
}