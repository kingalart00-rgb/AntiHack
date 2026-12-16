package me.antihack;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class AntiHack extends JavaPlugin implements Listener {

    // ---------- بيانات كل لاعب ----------
    private static final class Data {
        double vl;
        int grace = 80;              // مهلة (ticks) مفيش فيها فحص
        boolean banning;
        final Set<Integer> done = new HashSet<>();   // المراحل اللي اتنفذت
        Location lastPos;
        int hover;
        double rise;
        int iceTicks;
        Location speedPos;
        long speedTime;
        final ArrayDeque<Long> clicks = new ArrayDeque<>();
        long totemPopNanos;                                          // 0 = مفيش توتم اتفجر مؤخراً
        final ArrayDeque<double[]> rot = new ArrayDeque<>();         // {الوقت, yaw, pitch}
        final ArrayDeque<double[]> aimErr = new ArrayDeque<>();      // {yawErr, pitchErr}
        boolean hasRel;
        double lastRelX, lastRelZ;
        long lastAimMs;
    }

    private record Tier(double vl, String command) {}

    private final List<Tier> tiers = new ArrayList<>();
    private final Map<UUID, Data> players = new HashMap<>();
    private long tick = 0;

    // ---------- الإعدادات ----------
    private boolean dryRun;
    private double banThreshold, vlDecay;
    private String banCommand, banReason;
    private boolean speedOn, flyOn, reachOn, clickOn;
    private double maxSpeed, iceMult, speedPts;
    private int hoverTicks;
    private double maxRise, flyPts;
    private double maxReach, reachPts;
    private int maxCps;
    private double clickPts;
    private boolean ignoreBedrock;
    private int glideGrace, windGrace, riptideGrace;
    private boolean totemOn;
    private double totemMinMs, totemPts;
    private int totemMaxPing;
    private boolean aimOn, lockOn;
    private double snapDeg, snapMaxErr, snapPts, lockStd, lockPts;
    private int lockSamples;

    private void loadSettings() {
        dryRun = getConfig().getBoolean("dry-run", true);
        banThreshold = getConfig().getDouble("ban-threshold", 40);
        vlDecay = getConfig().getDouble("vl-decay", 2);
        banCommand = getConfig().getString("ban-command", "ban %player% %reason%");
        banReason = getConfig().getString("ban-reason", "Unfair advantage (%check%)");

        tiers.clear();
        for (Map<?, ?> m : getConfig().getMapList("punishments")) {
            Object v = m.get("vl");
            Object c = m.get("command");
            if (v instanceof Number n && c != null) tiers.add(new Tier(n.doubleValue(), String.valueOf(c)));
        }
        tiers.sort(Comparator.comparingDouble(Tier::vl));

        speedOn = getConfig().getBoolean("speed.enabled", true);
        maxSpeed = getConfig().getDouble("speed.max-blocks-per-second", 9.0);
        iceMult = getConfig().getDouble("speed.ice-multiplier", 2.2);
        speedPts = getConfig().getDouble("speed.points", 4);

        flyOn = getConfig().getBoolean("fly.enabled", true);
        hoverTicks = getConfig().getInt("fly.hover-ticks", 25);
        maxRise = getConfig().getDouble("fly.max-rise-blocks", 2.0);
        flyPts = getConfig().getDouble("fly.points", 5);

        reachOn = getConfig().getBoolean("reach.enabled", true);
        maxReach = getConfig().getDouble("reach.max-distance", 4.5);
        reachPts = getConfig().getDouble("reach.points", 8);

        clickOn = getConfig().getBoolean("autoclicker.enabled", true);
        maxCps = getConfig().getInt("autoclicker.max-cps", 22);
        clickPts = getConfig().getDouble("autoclicker.points", 6);

        ignoreBedrock = getConfig().getBoolean("ignore-bedrock", true);
        glideGrace = getConfig().getInt("grace.glide-ticks", 120);
        windGrace = getConfig().getInt("grace.wind-charge-ticks", 140);
        riptideGrace = getConfig().getInt("grace.riptide-ticks", 120);

        totemOn = getConfig().getBoolean("autototem.enabled", true);
        totemMinMs = getConfig().getDouble("autototem.min-reaction-ms", 100);
        totemMaxPing = getConfig().getInt("autototem.max-ping", 300);
        totemPts = getConfig().getDouble("autototem.points", 10);

        aimOn = getConfig().getBoolean("aimbot.enabled", true);
        snapDeg = getConfig().getDouble("aimbot.snap-degrees", 80);
        snapMaxErr = getConfig().getDouble("aimbot.snap-max-error", 2.0);
        snapPts = getConfig().getDouble("aimbot.snap-points", 6);
        lockOn = getConfig().getBoolean("aimbot.lock-enabled", true);
        lockSamples = getConfig().getInt("aimbot.lock-samples", 10);
        lockStd = getConfig().getDouble("aimbot.lock-max-std", 0.6);
        lockPts = getConfig().getDouble("aimbot.lock-points", 10);
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tickAll, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, () -> {
            for (Data d : players.values()) {
                d.vl = Math.max(0, d.vl - vlDecay);
                d.done.removeIf(i -> i >= tiers.size() || d.vl < tiers.get(i).vl() * 0.5);
            }
        }, 100L, 100L);
        getLogger().info("AntiHack enabled. dry-run = " + dryRun);
    }

    @Override
    public void onDisable() {
        players.clear();
    }

    private Data data(Player p) {
        return players.computeIfAbsent(p.getUniqueId(), k -> new Data());
    }

    private void grace(Player p, int ticks) {
        Data d = data(p);
        d.grace = Math.max(d.grace, ticks);
    }

    private boolean bypass(Player p) {
        return p.hasPermission("antihack.bypass");
    }

    /** لاعبي Bedrock (Floodgate) عندهم aim assist وتحكم مختلف، فبنستثنيهم من فحوصات القتال. */
    private boolean skipCombat(Player p) {
        if (bypass(p)) return true;
        return ignoreBedrock && p.getUniqueId().getMostSignificantBits() == 0L;
    }

    private boolean movementExempt(Player p) {
        GameMode gm = p.getGameMode();
        return gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR
                || p.getAllowFlight() || p.isFlying()
                || p.isGliding() || p.isRiptiding()
                || p.isInsideVehicle() || p.isSleeping()
                || bypass(p);
    }

    // ================= الفحص كل tick =================
    private void tickAll() {
        tick++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            Data d = data(p);
            Location now = p.getLocation();
            Location prev = d.lastPos;
            d.lastPos = now;

            if (prev == null || !Objects.equals(prev.getWorld(), now.getWorld())) {
                d.grace = Math.max(d.grace, 40);
                resetMotion(d);
                continue;
            }

            if (d.grace > 0) d.grace--;

            if (d.grace > 0 || p.isDead() || movementExempt(p)) {
                resetMotion(d);
                continue;
            }

            double dxz = Math.hypot(now.getX() - prev.getX(), now.getZ() - prev.getZ());
            double dy = now.getY() - prev.getY();

            // حركة ضخمة في tick واحد = تيليبورت مش هاك
            if (dxz > 10 || Math.abs(dy) > 10) {
                d.grace = 40;
                resetMotion(d);
                continue;
            }

            // جليد
            Material under = now.clone().subtract(0, 0.2, 0).getBlock().getType();
            if (under.name().endsWith("ICE")) d.iceTicks = 40;
            else if (d.iceTicks > 0) d.iceTicks--;

            if (flyOn) checkFly(p, d, dy);
            if (speedOn && tick % 10 == 0) checkSpeed(p, d, now);
        }
    }

    private void resetMotion(Data d) {
        d.hover = 0;
        d.rise = 0;
        d.speedPos = null;
    }

    // ---------- Speed ----------
    private void checkSpeed(Player p, Data d, Location now) {
        long t = System.nanoTime();
        if (d.speedPos == null) {
            d.speedPos = now;
            d.speedTime = t;
            return;
        }
        double secs = (t - d.speedTime) / 1_000_000_000.0;
        double dx = now.getX() - d.speedPos.getX();
        double dz = now.getZ() - d.speedPos.getZ();
        d.speedPos = now;
        d.speedTime = t;
        if (secs < 0.3) return;

        double speed = Math.sqrt(dx * dx + dz * dz) / secs;
        PotionEffect eff = p.getPotionEffect(PotionEffectType.SPEED);
        double limit = maxSpeed * (1 + 0.2 * (eff == null ? 0 : eff.getAmplifier() + 1));
        if (d.iceTicks > 0) limit *= iceMult;

        if (speed > limit) {
            flag(p, d, speedPts, "Speed",
                    String.format(Locale.ROOT, "%.1f b/s > %.1f", speed, limit));
        }
    }

    // ---------- Fly ----------
    private void checkFly(Player p, Data d, double dy) {
        if (p.hasPotionEffect(PotionEffectType.LEVITATION)
                || p.hasPotionEffect(PotionEffectType.SLOW_FALLING)
                || touchingSpecial(p)) {
            d.hover = 0;
            d.rise = 0;
            return;
        }

        Block support = supportBlock(p);
        if (support != null) {
            d.hover = 0;
            d.rise = 0;
            Material m = support.getType();
            // سلايم/سرير = ارتداد طبيعي
            if (m == Material.SLIME_BLOCK || Tag.BEDS.isTagged(m)) d.grace = Math.max(d.grace, 60);
            return;
        }

        // تعويم
        if (Math.abs(dy) < 0.005) {
            d.hover++;
            if (d.hover > hoverTicks) {
                d.hover = 0;
                if (!standingOnEntity(p)) {
                    flag(p, d, flyPts, "Fly", "hover in air");
                }
            }
        } else {
            d.hover = 0;
        }

        // صعود متواصل
        if (dy > 0.01) {
            d.rise += dy;
            if (d.rise > maxRise && !hasJumpBoost(p)) {
                flag(p, d, flyPts, "Fly",
                        String.format(Locale.ROOT, "rise %.1f blocks", d.rise));
                d.rise = 0;
            }
        } else if (dy < -0.01) {
            d.rise = 0;
        }
    }

    private static final PotionEffectType JUMP_EFFECT = resolveJump();

    private static PotionEffectType resolveJump() {
        // reflection علشان يشتغل على كل النسخ (الاسم اتغير من JUMP لـ JUMP_BOOST)
        for (String n : new String[]{"JUMP_BOOST", "JUMP"}) {
            try {
                return (PotionEffectType) PotionEffectType.class.getField(n).get(null);
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return null;
    }

    private boolean hasJumpBoost(Player p) {
        return JUMP_EFFECT != null && p.hasPotionEffect(JUMP_EFFECT);
    }

    /** البلوك اللي اللاعب واقف عليه (أو null لو في الهوا). */
    private Block supportBlock(Player p) {
        BoundingBox bb = p.getBoundingBox();
        World w = p.getWorld();
        int y1 = (int) Math.floor(bb.getMinY() - 0.2);
        int x0 = (int) Math.floor(bb.getMinX()), x1 = (int) Math.floor(bb.getMaxX());
        int z0 = (int) Math.floor(bb.getMinZ()), z1 = (int) Math.floor(bb.getMaxZ());
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                Block b = w.getBlockAt(x, y1, z);
                if (!b.isPassable()) return b;
                Block below = w.getBlockAt(x, y1 - 1, z);
                Material m = below.getType();
                if (Tag.FENCES.isTagged(m) || Tag.WALLS.isTagged(m) || Tag.FENCE_GATES.isTagged(m)) {
                    return below; // السياج ارتفاعه 1.5
                }
            }
        }
        return null;
    }

    /** ماء/سلالم/نسيج عنكبوت/سقالات... أي حاجة بتخلي الحركة مختلفة. */
    private boolean touchingSpecial(Player p) {
        if (p.isSwimming()) return true;
        BoundingBox bb = p.getBoundingBox();
        World w = p.getWorld();
        int yMin = (int) Math.floor(bb.getMinY() - 0.5);
        int yMax = (int) Math.floor(bb.getMaxY());
        int x0 = (int) Math.floor(bb.getMinX()), x1 = (int) Math.floor(bb.getMaxX());
        int z0 = (int) Math.floor(bb.getMinZ()), z1 = (int) Math.floor(bb.getMaxZ());
        for (int x = x0; x <= x1; x++) {
            for (int y = yMin; y <= yMax; y++) {
                for (int z = z0; z <= z1; z++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (special(b.getType())) return true;
                    BlockData bd = b.getBlockData();
                    if (bd instanceof Waterlogged wl && wl.isWaterlogged()) return true;
                }
            }
        }
        return false;
    }

    private static boolean special(Material m) {
        return m == Material.WATER || m == Material.LAVA || m == Material.COBWEB
                || m == Material.POWDER_SNOW || m == Material.BUBBLE_COLUMN
                || m == Material.SCAFFOLDING || m == Material.HONEY_BLOCK
                || m == Material.SWEET_BERRY_BUSH || Tag.CLIMBABLE.isTagged(m);
    }

    /** واقف على قارب/مركبة/شولكر... */
    private boolean standingOnEntity(Player p) {
        BoundingBox probe = p.getBoundingBox().clone().shift(0, -0.5, 0);
        for (Entity e : p.getNearbyEntities(2, 3, 2)) {
            if (e instanceof Item || e instanceof ExperienceOrb) continue;
            if (probe.overlaps(e.getBoundingBox())) return true;
        }
        return false;
    }

    // ================= Reach + Aimbot =================
    @EventHandler(ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player p)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (skipCombat(p)) return;

        Data d = data(p);

        if (reachOn) {
            BoundingBox bb = e.getEntity().getBoundingBox();
            Location eye = p.getEyeLocation();
            double cx = clamp(eye.getX(), bb.getMinX(), bb.getMaxX());
            double cy = clamp(eye.getY(), bb.getMinY(), bb.getMaxY());
            double cz = clamp(eye.getZ(), bb.getMinZ(), bb.getMaxZ());
            double dist = Math.sqrt(sq(eye.getX() - cx) + sq(eye.getY() - cy) + sq(eye.getZ() - cz));

            if (dist > maxReach) {
                flag(p, d, reachPts, "Reach",
                        String.format(Locale.ROOT, "%.2f blocks > %.2f", dist, maxReach));
            }
        }

        if (aimOn && e.getEntity() instanceof Player target) {
            checkAim(p, d, target);
        }
    }

    // ---------- تتبع حركة الكاميرا ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!aimOn) return;
        Location from = e.getFrom();
        Location to = e.getTo();
        if (to == null) return;
        if (from.getYaw() == to.getYaw() && from.getPitch() == to.getPitch()) return;
        Data d = data(e.getPlayer());
        d.rot.addLast(new double[]{System.currentTimeMillis(), to.getYaw(), to.getPitch()});
        while (d.rot.size() > 30) d.rot.pollFirst();
    }

    // ---------- Aimbot ----------
    private void checkAim(Player p, Data d, Player target) {
        Location eye = p.getEyeLocation();
        BoundingBox bb = target.getBoundingBox();
        double tx = (bb.getMinX() + bb.getMaxX()) / 2.0;
        double ty = (bb.getMinY() + bb.getMaxY()) / 2.0;
        double tz = (bb.getMinZ() + bb.getMaxZ()) / 2.0;
        double dx = tx - eye.getX(), dy = ty - eye.getY(), dz = tz - eye.getZ();
        double horiz = Math.sqrt(dx * dx + dz * dz);
        double dist = Math.sqrt(horiz * horiz + dy * dy);
        if (dist < 1.5) return; // قريب جداً = الزوايا مش دقيقة

        double needYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double needPitch = -Math.toDegrees(Math.atan2(dy, horiz));
        double yawErr = wrap(eye.getYaw() - needYaw);
        double pitchErr = eye.getPitch() - needPitch;
        double err = Math.hypot(yawErr, pitchErr);
        long now = System.currentTimeMillis();

        // 1) Snap: لفة كبيرة جداً في آخر 100ms وبتنتهي بتصويب دقيق على الهدف
        double[] ref = null;
        for (double[] smp : d.rot) {
            if (now - (long) smp[0] >= 100) ref = smp; else break;
        }
        if (ref != null) {
            double dyaw = Math.abs(wrap(eye.getYaw() - ref[1]));
            double dpitch = Math.abs(eye.getPitch() - ref[2]);
            if ((dyaw >= snapDeg || dpitch >= snapDeg * 0.6) && err <= snapMaxErr) {
                flag(p, d, snapPts, "Aimbot",
                        String.format(Locale.ROOT, "snap %.0f deg then error %.1f deg", Math.max(dyaw, dpitch * 1.6), err));
            }
        }

        // 2) Lock: التصويب ثابت بشكل آلي على مدار ضربات كتير والهدف بيتحرك
        if (lockOn) {
            if (now - d.lastAimMs > 30_000) {
                d.aimErr.clear();
                d.hasRel = false;
            }
            d.lastAimMs = now;
            Location pl = p.getLocation();
            Location tl = target.getLocation();
            double relX = tl.getX() - pl.getX();
            double relZ = tl.getZ() - pl.getZ();
            if (!d.hasRel || Math.hypot(relX - d.lastRelX, relZ - d.lastRelZ) >= 0.4) {
                d.hasRel = true;
                d.lastRelX = relX;
                d.lastRelZ = relZ;
                d.aimErr.addLast(new double[]{yawErr, pitchErr});
                while (d.aimErr.size() > lockSamples) d.aimErr.pollFirst();
                if (d.aimErr.size() >= lockSamples) {
                    double sy = std(d.aimErr, 0);
                    double sp = std(d.aimErr, 1);
                    if (sy < lockStd && sp < lockStd) {
                        flag(p, d, lockPts, "Aimbot",
                                String.format(Locale.ROOT, "lock (std %.2f / %.2f)", sy, sp));
                        d.aimErr.clear();
                    }
                }
            }
        }
    }

    private static double std(ArrayDeque<double[]> q, int idx) {
        double mean = 0;
        for (double[] a : q) mean += a[idx];
        mean /= q.size();
        double v = 0;
        for (double[] a : q) v += sq(a[idx] - mean);
        return Math.sqrt(v / q.size());
    }

    private static double wrap(double a) {
        a %= 360.0;
        if (a >= 180.0) a -= 360.0;
        if (a < -180.0) a += 360.0;
        return a;
    }

    // ================= AutoTotem =================
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTotemPop(EntityResurrectEvent e) {
        if (!totemOn) return;
        if (!(e.getEntity() instanceof Player p)) return;
        data(p).totemPopNanos = System.nanoTime();
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwapHands(PlayerSwapHandItemsEvent e) {
        if (!totemOn) return;
        Player p = e.getPlayer();
        if (skipCombat(p)) return;
        ItemStack off = e.getOffHandItem();
        if (off != null && off.getType() == Material.TOTEM_OF_UNDYING) totemEquipped(p);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInvClick(InventoryClickEvent e) {
        if (!totemOn) return;
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (skipCombat(p)) return;
        if (data(p).totemPopNanos == 0) return;

        ItemStack moved = null;
        if (e.getClick() == ClickType.SWAP_OFFHAND) {
            moved = e.getCurrentItem();
        } else if (e.getClickedInventory() instanceof PlayerInventory && e.getSlot() == 40) {
            if (e.getClick() == ClickType.NUMBER_KEY) {
                moved = p.getInventory().getItem(e.getHotbarButton());
            } else {
                moved = e.getCursor();
            }
        }
        if (moved != null && moved.getType() == Material.TOTEM_OF_UNDYING) totemEquipped(p);
    }

    private void totemEquipped(Player p) {
        Data d = data(p);
        if (d.totemPopNanos == 0) return;
        long dtMs = (System.nanoTime() - d.totemPopNanos) / 1_000_000L;
        d.totemPopNanos = 0;
        if (dtMs > 2000) return;
        int ping = p.getPing();
        if (ping > totemMaxPing) return;
        // الإنسان محتاج: البنج + زمن رد فعل (150ms على الأقل). الهاك بيرد في أقل من كده بكتير.
        if (dtMs - ping < totemMinMs) {
            flag(p, d, totemPts, "AutoTotem",
                    dtMs + " ms after pop (ping " + ping + ")");
        }
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static double sq(double v) {
        return v * v;
    }

    // ================= AutoClicker =================
    @EventHandler
    public void onSwing(PlayerAnimationEvent e) {
        if (!clickOn) return;
        if (e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        Player p = e.getPlayer();
        if (skipCombat(p)) return;

        Data d = data(p);
        long now = System.currentTimeMillis();
        d.clicks.addLast(now);
        while (!d.clicks.isEmpty() && now - d.clicks.peekFirst() > 1000) d.clicks.pollFirst();

        if (d.clicks.size() > maxCps) {
            flag(p, d, clickPts, "AutoClicker", d.clicks.size() + " CPS > " + maxCps);
            d.clicks.clear();
        }
    }

    // ================= استثناءات (لتقليل الـ false positives) =================
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Data nd = new Data();
        Location l = e.getPlayer().getLocation();
        nd.rot.add(new double[]{System.currentTimeMillis() - 1000, l.getYaw(), l.getPitch()});
        players.put(e.getPlayer().getUniqueId(), nd);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        players.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        grace(e.getPlayer(), 40);
        data(e.getPlayer()).rot.clear();
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        grace(e.getPlayer(), 60);
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent e) {
        grace(e.getPlayer(), 60);
    }

    @EventHandler
    public void onGameMode(PlayerGameModeChangeEvent e) {
        grace(e.getPlayer(), 60);
    }

    @EventHandler
    public void onToggleFlight(PlayerToggleFlightEvent e) {
        grace(e.getPlayer(), 60);
    }

    @EventHandler
    public void onVelocity(PlayerVelocityEvent e) {
        grace(e.getPlayer(), 40); // knockback / انفجار / ويند تشارج
    }

    // إليترا: بداية الطيران أو نهايته (تبديل الشيست/الإليترا) = مهلة، علشان السرعة اللي بتفضل بعد الهبوط
    @EventHandler
    public void onGlideToggle(EntityToggleGlideEvent e) {
        if (e.getEntity() instanceof Player p) grace(p, glideGrace);
    }

    // ترايدنت الـ Riptide
    @EventHandler
    public void onRiptide(PlayerRiptideEvent e) {
        grace(e.getPlayer(), riptideGrace);
    }

    // ويند تشارج: اللي رماه + أي لاعب قريب من الانفجار
    private static boolean isWindCharge(Entity en) {
        return en.getClass().getSimpleName().contains("WindCharge");
    }

    @EventHandler
    public void onProjectileLaunch(ProjectileLaunchEvent e) {
        if (!isWindCharge(e.getEntity())) return;
        if (e.getEntity().getShooter() instanceof Player p) grace(p, windGrace);
    }

    @EventHandler
    public void onProjectileHit(ProjectileHitEvent e) {
        if (!isWindCharge(e.getEntity())) return;
        Location loc = e.getEntity().getLocation();
        World w = loc.getWorld();
        if (w == null) return;
        for (Player p : w.getPlayers()) {
            if (p.getLocation().distanceSquared(loc) <= 100) grace(p, windGrace); // 10 بلوك
        }
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) {
            EntityDamageEvent.DamageCause c = e.getCause();
            boolean blast = c == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                    || c == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION;
            grace(p, blast ? 100 : 30);
        }
    }

    // ================= المخالفات والبان =================
    private void flag(Player p, Data d, double pts, String check, String detail) {
        if (d.banning) return;
        d.vl += pts;
        alert("&c[AntiHack] &f" + p.getName() + " &7failed &e" + check
                + " &7(" + detail + ") &8VL=" + String.format(Locale.ROOT, "%.0f", d.vl)
                + "/" + String.format(Locale.ROOT, "%.0f", banThreshold));

        if (tiers.isEmpty()) {
            // النظام القديم: بان واحد عند ban-threshold
            if (d.vl >= banThreshold) {
                if (dryRun) {
                    alert("&c[AntiHack] &f" + p.getName() + " &6WOULD BE BANNED &7(dry-run is ON, no ban executed)");
                    d.vl = 0;
                    return;
                }
                d.banning = true;
                ban(p, check);
            }
            return;
        }

        // نظام المراحل
        for (int i = 0; i < tiers.size(); i++) {
            Tier t = tiers.get(i);
            if (d.vl >= t.vl() && d.done.add(i)) {
                String cmd = fill(t.command(), p, check, d.vl);
                if (dryRun) {
                    alert("&c[AntiHack] &f" + p.getName() + " &6WOULD RUN &7(dry-run): /" + cmd);
                } else {
                    runCommand(p, cmd);
                }
            }
        }
        if (d.vl >= tiers.get(tiers.size() - 1).vl()) {
            d.vl = 0;
            d.done.clear();
        }
    }

    private String fill(String cmd, Player p, String check, double vl) {
        return cmd.replace("%player%", p.getName())
                .replace("%reason%", banReason.replace("%check%", check))
                .replace("%check%", check)
                .replace("%vl%", String.format(Locale.ROOT, "%.0f", vl));
    }

    private void runCommand(Player p, String cmd) {
        String name = p.getName();
        Bukkit.getScheduler().runTask(this, () -> {
            alert("&c[AntiHack] &6PUNISH &f" + name + " &7: /" + cmd);
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
        });
    }

    private void ban(Player p, String check) {
        String name = p.getName();
        String reason = banReason.replace("%check%", check);
        String cmd = banCommand.replace("%player%", name).replace("%reason%", reason);
        Bukkit.getScheduler().runTask(this, () -> {
            alert("&c[AntiHack] &4BANNED &f" + name + " &7(" + check + ")");
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
            if (p.isOnline()) p.kick(Component.text(reason));
        });
    }

    private void alert(String msg) {
        String m = ChatColor.translateAlternateColorCodes('&', msg);
        for (Player a : Bukkit.getOnlinePlayers()) {
            if (a.hasPermission("antihack.alerts")) a.sendMessage(m);
        }
        getLogger().info(ChatColor.stripColor(m));
    }

    // ================= الأوامر =================
    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length == 0) {
            s.sendMessage(ChatColor.YELLOW + "/antihack reload | /antihack vl [player]");
            return true;
        }
        if (a[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            loadSettings();
            players.values().forEach(x -> x.done.clear());
            s.sendMessage(ChatColor.GREEN + "AntiHack config reloaded. dry-run = " + dryRun);
            return true;
        }
        if (a[0].equalsIgnoreCase("vl")) {
            if (a.length >= 2) {
                Player t = Bukkit.getPlayerExact(a[1]);
                if (t == null) {
                    s.sendMessage(ChatColor.RED + "Player not online.");
                } else {
                    s.sendMessage(ChatColor.YELLOW + t.getName() + " VL = "
                            + String.format(Locale.ROOT, "%.1f", data(t).vl));
                }
            } else {
                for (Player t : Bukkit.getOnlinePlayers()) {
                    double vl = data(t).vl;
                    if (vl > 0) s.sendMessage(ChatColor.YELLOW + t.getName() + " VL = "
                            + String.format(Locale.ROOT, "%.1f", vl));
                }
            }
            return true;
        }
        return false;
    }
}
