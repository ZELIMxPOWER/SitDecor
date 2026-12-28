package powerstudio.sitdecor;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.FluidCollisionMode;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.UUID;

public class SitDecor extends JavaPlugin implements Listener {

    private record Seat(ArmorStand stand, Location spot, Material type) {}
    private record Pending(Block block, long until) {}

    private final Map<UUID, Pending> pending = new HashMap<>();
    private boolean anyBlock;

    private final Map<UUID, Seat> seats = new HashMap<>();
    private final Set<Material> blocks = new HashSet<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        anyBlock = getConfig().getBoolean("any-block", true);
        loadBlocks();
        getServer().getPluginManager().registerEvents(this, this);
        // каждый тик проверяем, можно ли ещё сидеть
        getServer().getScheduler().runTaskTimer(this, () -> {
            checkCombo();
            // кто не сидит, тому возвращаем обычную дальность
            for (Player online : getServer().getOnlinePlayers()) {
                setRange(online, seats.containsKey(online.getUniqueId()));
            }
            for (Map.Entry<UUID, Seat> entry : List.copyOf(seats.entrySet())) {
                Player player = getServer().getPlayer(entry.getKey());
                Seat seat = entry.getValue();
                if (player == null) continue;
                if (under(seat.spot()).getType() != seat.type() || wet(seat.spot())
                        || obstructed(seat.spot())) {
                    release(player);
                } else if (!player.getCurrentInput().isJump()) {
                    // пока зажат пробел, тело не крутится: можно осмотреться
                    // сиденье крутится вместе с игроком, поэтому можно повернуться на 360
                    seat.stand().setRotation(player.getLocation().getYaw(), 0);
                }
            }
        }, 1L, 1L);
    }

    @Override
    public void onDisable() {
        getServer().getOnlinePlayers().forEach(p -> setRange(p, false));
        for (UUID id : java.util.List.copyOf(seats.keySet())) {
            Player player = getServer().getPlayer(id);
            if (player != null) standUpNow(player);
        }
    }

    // собирает список разрешённых блоков по категориям из config.yml
    private void loadBlocks() {
        for (Material m : Material.values()) {
            if (m.isLegacy() || !m.isBlock()) continue;
            String category = category(m);
            boolean allowed = category == null
                    ? anyBlock && m.isSolid()
                    : getConfig().getBoolean("categories." + category, true);
            // ковры не считаются твёрдыми, но у них есть категория
            if (allowed) {
                blocks.add(m);
            }
        }
        for (String name : getConfig().getStringList("exclude")) {
            Material m = Material.matchMaterial(name);
            if (m != null) blocks.remove(m);
            else getLogger().warning("Неизвестный блок в exclude: " + name);
        }
        getLogger().info("Блоков для сидения: " + blocks.size());
    }

    private String category(Material m) {
        if (Tag.WOOL_CARPETS.isTagged(m)
                || m == Material.MOSS_CARPET
                || m == Material.PALE_MOSS_CARPET) return "carpets";

        boolean slab = Tag.SLABS.isTagged(m);
        if (!slab && !Tag.STAIRS.isTagged(m)) return null;

        String type;
        if (Tag.WOODEN_SLABS.isTagged(m) || Tag.WOODEN_STAIRS.isTagged(m)) type = "wooden";
        else if (m.name().contains("COPPER")) type = "copper";
        else type = "stone";
        return type + (slab ? "-slabs" : "-stairs");
    }

    private Block under(Location spot) {
        return spot.clone().subtract(0, 0.01, 0).getBlock();
    }

    private boolean wet(Location spot) {
        for (Block block : List.of(under(spot), spot.getBlock())) {
            if (block.isLiquid()) return true;
            if (block.getBlockData() instanceof Waterlogged w && w.isWaterlogged()) return true;
        }
        return false;
    }

    // Shift + Ctrl (бег), стоя на месте: предметы в руках не мешают
    private void checkCombo() {
        for (Player player : getServer().getOnlinePlayers()) {
            var input = player.getCurrentInput();
            if (!player.isSneaking() || !input.isSprint()
                    || input.isForward() || input.isBackward()
                    || input.isLeft() || input.isRight()
                    || !canSit(player)) continue;
            // садимся, когда игрок отпустит Shift (в течение 1 секунды)
            pending.put(player.getUniqueId(),
                    new Pending(under(player.getLocation()), System.currentTimeMillis() + 1000));
        }
    }

    // коробка вокруг опорного блока: 3 в стороны, 4 вверх, 2 вниз
    private boolean inReach(Player player, Block block) {
        Block base = under(seats.get(player.getUniqueId()).spot());
        int side = getConfig().getInt("reach-side", 3);
        int dy = block.getY() - base.getY();
        return dy <= getConfig().getInt("reach-up", 4)
                && dy >= -getConfig().getInt("reach-down", 2)
                && Math.abs(block.getX() - base.getX()) <= side
                && Math.abs(block.getZ() - base.getZ()) <= side;
    }

    // настоящая досягаемость: дальние блоки и мобы у сидящего даже не выделяются
    private void setRange(Player player, boolean sitting) {
        // с блоком в руке дальность обычная, чтобы дотянуться до грани опоры;
        // зону всё равно проверяют события
        boolean shorten = sitting
                && !isPlaceable(player.getInventory().getItemInMainHand().getType())
                && !isPlaceable(player.getInventory().getItemInOffHand().getType());
        range(player, Attribute.BLOCK_INTERACTION_RANGE, shorten, -1.0,
                AttributeModifier.Operation.ADD_NUMBER);
        range(player, Attribute.ENTITY_INTERACTION_RANGE, sitting, -0.5,
                AttributeModifier.Operation.MULTIPLY_SCALAR_1);
    }

    // блоки, которые по клику что-то делают: за зоной их трогать нельзя
    private boolean isUsable(Block block) {
        String name = block.getType().name();
        return block.getState() instanceof org.bukkit.inventory.InventoryHolder
                || name.endsWith("BUTTON") || name.endsWith("DOOR") || name.endsWith("_GATE")
                || name.endsWith("_BED") || name.endsWith("ANVIL")
                || java.util.Set.of("LEVER", "CRAFTING_TABLE", "REPEATER", "COMPARATOR",
                        "NOTE_BLOCK", "ENDER_CHEST").contains(name);
    }

    private boolean isPlaceable(Material material) {
        return material.isBlock() && !material.isAir();
    }

    // ставить блоки можно только внутри зоны
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (seats.containsKey(player.getUniqueId()) && !inReach(player, event.getBlockPlaced())) {
            event.setCancelled(true);
        }
    }

    private void range(Player player, Attribute attribute, boolean sitting,
                       double amount, AttributeModifier.Operation operation) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance == null) return;
        NamespacedKey key = new NamespacedKey(this, "sit_range");
        AttributeModifier old = instance.getModifiers().stream()
                .filter(m -> m.getKey().equals(key)).findFirst().orElse(null);
        if (sitting && old == null) {
            instance.addModifier(new AttributeModifier(key, amount, operation, EquipmentSlotGroup.ANY));
        } else if (!sitting && old != null) {
            instance.removeModifier(old);
        }
    }

    // есть ли твёрдый блок там, где было бы тело стоящего игрока
    private boolean obstructed(Location spot) {
        BoundingBox body = new BoundingBox(
                spot.getX() - 0.299, spot.getY() + 0.6, spot.getZ() - 0.299,
                spot.getX() + 0.299, spot.getY() + 1.79, spot.getZ() + 0.299);
        for (int x = floor(body.getMinX()); x <= floor(body.getMaxX()); x++) {
            for (int y = floor(body.getMinY()); y <= floor(body.getMaxY()); y++) {
                for (int z = floor(body.getMinZ()); z <= floor(body.getMaxZ()); z++) {
                    Block block = spot.getWorld().getBlockAt(x, y, z);
                    for (BoundingBox part : block.getCollisionShape().getBoundingBoxes()) {
                        if (part.clone().shift(x, y, z).overlaps(body)) return true;
                    }
                }
            }
        }
        return false;
    }

    private int floor(double value) {
        return (int) Math.floor(value);
    }

    // поднимаем игрока без телепорта: дальше игра обращается с ним как со стоящим
    private void release(Player player) {
        Seat seat = seats.remove(player.getUniqueId());
        if (seat == null) return;
        player.leaveVehicle();
        seat.stand().remove();
    }

    // поршни: встаём ДО того, как блок доедет до игрока
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExtend(BlockPistonExtendEvent event) {
        piston(event.getBlock(), event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRetract(BlockPistonRetractEvent event) {
        piston(event.getBlock(), event.getBlocks(), event.getDirection());
        piston(event.getBlock(), event.getBlocks(), event.getDirection().getOppositeFace());
    }

    private void piston(Block piston, List<Block> moved, BlockFace direction) {
        List<Block> targets = new ArrayList<>();
        targets.add(piston.getRelative(direction));
        for (Block block : moved) {
            targets.add(block);
            targets.add(block.getRelative(direction));
        }
        for (UUID id : List.copyOf(seats.keySet())) {
            Player player = getServer().getPlayer(id);
            if (player == null) continue;
            Location spot = seats.get(id).spot();
            BoundingBox body = new BoundingBox(
                    spot.getX() - 0.3, spot.getY() - 0.05, spot.getZ() - 0.3,
                    spot.getX() + 0.3, spot.getY() + 1.8, spot.getZ() + 0.3);
            if (targets.stream().anyMatch(b -> spot.getWorld().equals(b.getWorld())
                    && BoundingBox.of(b).overlaps(body))) release(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (seats.containsKey(player.getUniqueId()) && !inReach(player, event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent event) {
        Block clicked = event.getClickedBlock();
        Player player = event.getPlayer();
        if (clicked == null || !seats.containsKey(player.getUniqueId())) return;
        if (inReach(player, clicked)) return;
        // ставим блок в доступное место, опираясь на дальний блок
        Material held = event.getItem() == null ? Material.AIR : event.getItem().getType();
        if (event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK
                && held != Material.AIR && held.isBlock()
                && inReach(player, clicked.getRelative(event.getBlockFace()))
                && !isUsable(clicked)) {
            // ничего не запрещаем: запрет взаимодействия отменил бы и установку
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onUseEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (seats.containsKey(player.getUniqueId())
                && !inReach(player, event.getRightClicked().getLocation().getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent event) {
        if (event.isSneaking()) return;
        Pending wait = pending.remove(event.getPlayer().getUniqueId());
        if (wait == null || wait.until() < System.currentTimeMillis()) return;
        // на следующем тике, когда Shift уже отпущен
        getServer().getScheduler().runTask(this, () -> {
            Player player = event.getPlayer();
            if (player.isOnline() && canSit(player)
                    && under(player.getLocation()).equals(wait.block())) sit(player);
        });
    }

    private boolean canSit(Player player) {
        if (player.isDead() || player.isInsideVehicle() || !player.isOnGround()
                || player.isGliding() || player.isSwimming() || player.getFallDistance() > 0) return false;
        Location spot = player.getLocation();
        // кликнуть нужно именно по блоку, на котором стоишь
        Block block = under(spot);
        return blocks.contains(block.getType())
                && !block.getType().name().endsWith("PRESSURE_PLATE")
                && !wet(spot)
                && !obstructed(spot)
                // одно место на блок
                && seats.values().stream().noneMatch(seat -> under(seat.spot()).equals(block));
    }

    private void sit(Player player) {
        Location spot = player.getLocation();

        ArmorStand stand = player.getWorld().spawn(spot, ArmorStand.class, s -> {
            s.setMarker(true);
            s.setInvisible(true);
            s.setGravity(false);
            s.setPersistent(false);
        });
        if (stand.addPassenger(player)) {
            seats.put(player.getUniqueId(), new Seat(stand, spot, under(spot).getType()));
        } else {
            stand.remove();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDismount(EntityDismountEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        Entity vehicle = event.getDismounted();
        Seat seat = seats.get(player.getUniqueId());
        if (seat == null || !seat.stand().equals(vehicle)) return;
        seats.remove(player.getUniqueId());

        // на следующем тике возвращаем игрока ровно туда, где он стоял
        getServer().getScheduler().runTask(this, () -> {
            seat.stand().remove();
            if (player.isOnline() && !player.isDead()) putBack(player, seat);
        });
    }

    private void putBack(Player player, Seat seat) {
        Location spot = seat.spot();
        Location now = player.getLocation();
        // игрок уже пересел в лодку, вагонетку и т. п.
        if (player.isInsideVehicle()) return;
        // только если блок на месте и над ним свободно
        if (under(spot).getType() != seat.type()
                || obstructed(spot)) return;
        // не отменяем телепорт жемчугом или командой
        if (!now.getWorld().equals(spot.getWorld()) || now.distanceSquared(spot) > 4) return;
        Location target = spot.clone();
        target.setYaw(now.getYaw());
        target.setPitch(now.getPitch());
        player.teleport(target);
    }

    private void standUpNow(Player player) {
        Seat seat = seats.remove(player.getUniqueId());
        if (seat == null) return;
        player.leaveVehicle();
        putBack(player, seat);
        seat.stand().remove();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        // без телепорта назад, чтобы не гасить отбрасывание
        Seat seat = seats.remove(player.getUniqueId());
        if (seat == null) return;
        player.leaveVehicle();
        seat.stand().remove();
    }

    // сидя нельзя выстрелить там, где присевший на Shift попал бы в блок
    @EventHandler(ignoreCancelled = true)
    public void onShoot(ProjectileLaunchEvent event) {
        if (!(event.getEntity().getShooter() instanceof Player player)) return;
        Seat seat = seats.get(player.getUniqueId());
        if (seat == null) return;

        // 1.27 это высота глаз присевшего игрока в ванили
        Location eyes = seat.spot().clone().add(0, 1.27, 0);
        RayTraceResult hit = eyes.getWorld().rayTraceBlocks(eyes,
                player.getLocation().getDirection(), 8, FluidCollisionMode.NEVER, true);

        // пол не считается, только блоки выше уровня "под стеной"
        if (hit != null && hit.getHitPosition().getY() > seat.spot().getY() + 1.0) {
            event.setCancelled(true);
        }
    }

    // телепорт сидящего: убираем сиденье и не возвращаем игрока назад
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Seat seat = seats.remove(event.getPlayer().getUniqueId());
        if (seat == null) return;
        event.getPlayer().leaveVehicle();
        seat.stand().remove();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        setRange(event.getPlayer(), false);
        pending.remove(event.getPlayer().getUniqueId());
        standUpNow(event.getPlayer());
    }
}
