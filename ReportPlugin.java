package com.funreports;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.lang.reflect.Type;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.stream.Collectors;

public class ReportPlugin extends JavaPlugin implements CommandExecutor, Listener {

    private static final int PAGE_SIZE = 45;
    private static final long COOLDOWN_MS = 60_000L; // 60 секунд между жалобами
    private static final SimpleDateFormat DATE_FORMAT = new SimpleDateFormat("dd.MM HH:mm");

    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private File dataFile;
    private List<ReportEntry> reports = new ArrayList<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    @Override
    public void onEnable() {
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        dataFile = new File(getDataFolder(), "reports.json");
        loadReports();

        Objects.requireNonNull(getCommand("report")).setExecutor(this);
        Objects.requireNonNull(getCommand("reports")).setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);

        getLogger().info("FunReports успешно запущен (Spigot 1.21.1)! Активных жалоб: " + reports.size());
    }

    @Override
    public void onDisable() {
        saveReports();
    }

    // ==================== КОМАНДЫ ====================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(color("&cКоманда доступна только игрокам."));
            return true;
        }

        if (command.getName().equalsIgnoreCase("report")) {
            handleReportCommand(player, args);
            return true;
        }

        if (command.getName().equalsIgnoreCase("reports")) {
            if (!player.hasPermission("funreports.mod")) {
                player.sendMessage(color("&cУ вас нет прав для просмотра жалоб."));
                return true;
            }
            openReportsGui(player, 0);
            return true;
        }

        return false;
    }

    private void handleReportCommand(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(color("&eИспользование: &f/report <игрок> <причина>"));
            return;
        }

        long now = System.currentTimeMillis();
        long last = cooldowns.getOrDefault(player.getUniqueId(), 0L);
        if (now - last < COOLDOWN_MS && !player.hasPermission("funreports.mod")) {
            long secLeft = (COOLDOWN_MS - (now - last)) / 1000L + 1;
            player.sendMessage(color("&cПодождите " + secLeft + " сек. перед отправкой следующей жалобы."));
            return;
        }

        String targetName = args[0];
        Player onlineTarget = Bukkit.getPlayerExact(targetName);
        if (onlineTarget == null) {
            player.sendMessage(color("&cИгрок &f" + targetName + " &cсейчас не в сети."));
            return;
        }

        if (onlineTarget.getUniqueId().equals(player.getUniqueId())) {
            player.sendMessage(color("&cНельзя пожаловаться на самого себя."));
            return;
        }

        String reason = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim();
        if (reason.length() > 100) {
            reason = reason.substring(0, 100);
        }

        ReportEntry entry = new ReportEntry(
                UUID.randomUUID().toString(),
                onlineTarget.getUniqueId().toString(),
                onlineTarget.getName(),
                player.getUniqueId().toString(),
                player.getName(),
                reason,
                now
        );
        reports.add(0, entry);
        saveReports();
        cooldowns.put(player.getUniqueId(), now);

        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
        player.sendMessage(color("&a✔ Жалоба на &f" + onlineTarget.getName() + " &aотправлена! Причина: &e" + reason));

        // Уведомление всем модераторам онлайн
        String alert = color("&8[&cРепорт&8] &e" + player.getName() + " &7→ &c" + onlineTarget.getName()
                + " &7| Причина: &f" + reason + " &8(/reports)");
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("funreports.mod")) {
                staff.sendMessage(alert);
                staff.playSound(staff.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.5f);
            }
        }
    }

    // ==================== GUI ====================

    private void openReportsGui(Player player, int page) {
        int maxPage = Math.max(0, (reports.size() - 1) / PAGE_SIZE);
        int safePage = Math.max(0, Math.min(page, maxPage));

        ReportsHolder holder = new ReportsHolder(safePage);
        Inventory inv = Bukkit.createInventory(holder, 54,
                color("&8Жалобы &7(" + (safePage + 1) + "/" + (maxPage + 1) + ") • &c" + reports.size()));

        int start = safePage * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, reports.size());

        for (int i = start; i < end; i++) {
            ReportEntry entry = reports.get(i);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            if (meta != null) {
                OfflinePlayer target = Bukkit.getOfflinePlayer(UUID.fromString(entry.targetUuid));
                meta.setOwningPlayer(target);
                meta.setDisplayName(color("&c&l" + entry.targetName));
                List<String> lore = List.of(
                        color("&8&m────────────────────"),
                        color("&7Отправитель: &f" + entry.reporterName),
                        color("&7Причина: &e" + entry.reason),
                        color("&7Время: &f" + DATE_FORMAT.format(new Date(entry.createdAt))),
                        color("&7Статус: " + (Bukkit.getPlayer(UUID.fromString(entry.targetUuid)) != null ? "&aОнлайн" : "&7Офлайн")),
                        color("&8&m────────────────────"),
                        color("&aНажмите, чтобы открыть действия")
                );
                meta.setLore(lore);
                head.setItemMeta(meta);
            }
            int slot = i - start;
            inv.setItem(slot, head);
            holder.slotToReportId.put(slot, entry.id);
        }

        ItemStack glass = makeItem(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 45; i < 54; i++) inv.setItem(i, glass);

        if (safePage > 0) {
            inv.setItem(45, makeItem(Material.ARROW, "&e« Предыдущая страница", List.of()));
        }
        if (safePage < maxPage) {
            inv.setItem(53, makeItem(Material.ARROW, "&eСледующая страница »", List.of()));
        }

        inv.setItem(49, makeItem(Material.NETHER_STAR, "&bОбновить список",
                List.of("&7Всего активных жалоб: &e" + reports.size())));

        player.openInventory(inv);
    }

    private void openActionGui(Player mod, ReportEntry entry) {
        ActionHolder holder = new ActionHolder(entry.id);
        Inventory inv = Bukkit.createInventory(holder, 27, color("&8Действия: &c" + entry.targetName));

        ItemStack bg = makeItem(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, bg);

        // Инфо о жалобе
        inv.setItem(4, makeItem(Material.PAPER, "&eЖалоба на &c" + entry.targetName, List.of(
                "&7Отправитель: &f" + entry.reporterName,
                "&7Причина: &f" + entry.reason,
                "&7Время: &f" + DATE_FORMAT.format(new Date(entry.createdAt))
        )));

        // Быстрые наказания и действия
        inv.setItem(10, makeItem(Material.ENDER_PEARL, "&bТелепорт к игроку",
                List.of("&7Переместиться к &f" + entry.targetName)));

        inv.setItem(11, makeItem(Material.ORANGE_DYE, "&6Мут 30 минут",
                List.of("&7Команда: &f/mute " + entry.targetName + " 30m", "&7И закрывает жалобу")));

        inv.setItem(12, makeItem(Material.YELLOW_DYE, "&eКик",
                List.of("&7Команда: &f/kick " + entry.targetName, "&7И закрывает жалобу")));

        inv.setItem(14, makeItem(Material.RED_DYE, "&cБан 1 день",
                List.of("&7Команда: &f/tempban " + entry.targetName + " 1d", "&7И закрывает жалобу")));

        inv.setItem(15, makeItem(Material.REDSTONE_BLOCK, "&4&lБан 7 дней",
                List.of("&7Команда: &f/tempban " + entry.targetName + " 7d", "&7И закрывает жалобу")));

        inv.setItem(16, makeItem(Material.LIME_STAINED_GLASS_PANE, "&aЗакрыть жалобу",
                List.of("&7Удалить репорт без наказания")));

        inv.setItem(22, makeItem(Material.ARROW, "&7← Назад к списку", List.of()));

        mod.openInventory(inv);
    }

    // ==================== КЛИКИ ====================

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        InventoryHolder holder = event.getInventory().getHolder();

        if (holder instanceof ReportsHolder rh) {
            event.setCancelled(true);
            int slot = event.getRawSlot();
            if (slot < 0 || slot >= 54) return;

            if (slot == 45 && rh.page > 0) {
                openReportsGui(player, rh.page - 1);
                return;
            }
            if (slot == 53) {
                openReportsGui(player, rh.page + 1);
                return;
            }
            if (slot == 49) {
                openReportsGui(player, rh.page);
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.2f);
                return;
            }

            String reportId = rh.slotToReportId.get(slot);
            if (reportId == null) return;

            ReportEntry entry = findReport(reportId);
            if (entry == null) {
                player.sendMessage(color("&cЭта жалоба уже закрыта."));
                openReportsGui(player, rh.page);
                return;
            }
            openActionGui(player, entry);
            return;
        }

        if (holder instanceof ActionHolder ah) {
            event.setCancelled(true);
            int slot = event.getRawSlot();
            if (slot < 0 || slot >= 27) return;

            if (slot == 22) {
                openReportsGui(player, 0);
                return;
            }

            ReportEntry entry = findReport(ah.reportId);
            if (entry == null) {
                player.sendMessage(color("&cЭта жалоба уже закрыта."));
                openReportsGui(player, 0);
                return;
            }

            switch (slot) {
                case 10 -> { // Телепорт
                    Player target = Bukkit.getPlayer(UUID.fromString(entry.targetUuid));
                    if (target == null) {
                        player.sendMessage(color("&cИгрок &f" + entry.targetName + " &cсейчас офлайн."));
                        return;
                    }
                    player.closeInventory();
                    player.teleport(target.getLocation());
                    player.sendMessage(color("&aВы телепортировались к &f" + target.getName()));
                }
                case 11 -> { // Мут 30m
                    dispatchPunishment(player, entry, "mute " + entry.targetName + " 30m " + entry.reason, "Мут 30м");
                }
                case 12 -> { // Кик
                    Player target = Bukkit.getPlayer(UUID.fromString(entry.targetUuid));
                    if (target != null) {
                        target.kickPlayer(color("&cВы были кикнуты по жалобе.
&7Причина: &f" + entry.reason));
                    } else {
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "kick " + entry.targetName + " " + entry.reason);
                    }
                    closeReport(player, entry, "Кик");
                }
                case 14 -> { // Бан 1d
                    dispatchPunishment(player, entry, "tempban " + entry.targetName + " 1d " + entry.reason, "Бан 1д");
                }
                case 15 -> { // Бан 7d
                    dispatchPunishment(player, entry, "tempban " + entry.targetName + " 7d " + entry.reason, "Бан 7д");
                }
                case 16 -> { // Закрыть без наказания
                    closeReport(player, entry, "Отклонено / Закрыто");
                }
            }
        }
    }

    private void dispatchPunishment(Player mod, ReportEntry entry, String command, String label) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
        closeReport(mod, entry, label);
    }

    private void closeReport(Player mod, ReportEntry entry, String actionLabel) {
        reports.remove(entry);
        saveReports();
        mod.playSound(mod.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
        mod.sendMessage(color("&a✔ Жалоба на &f" + entry.targetName + " &aобработана (&e" + actionLabel + "&a)."));
        openReportsGui(mod, 0);
    }

    // ==================== УТИЛИТЫ ====================

    private ReportEntry findReport(String id) {
        return reports.stream().filter(r -> r.id.equals(id)).findFirst().orElse(null);
    }

    private ItemStack makeItem(Material mat, String name, List<String> lore) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(color(name));
            meta.setLore(lore.stream().map(this::color).collect(Collectors.toList()));
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    private void loadReports() {
        if (!dataFile.exists()) return;
        try (FileReader reader = new FileReader(dataFile)) {
            Type listType = new TypeToken<ArrayList<ReportEntry>>() {}.getType();
            List<ReportEntry> loaded = gson.fromJson(reader, listType);
            if (loaded != null) {
                reports = loaded;
            }
        } catch (IOException e) {
            getLogger().severe("Ошибка загрузки reports.json: " + e.getMessage());
        }
    }

    private void saveReports() {
        try (FileWriter writer = new FileWriter(dataFile)) {
            gson.toJson(reports, writer);
        } catch (IOException e) {
            getLogger().severe("Ошибка сохранения reports.json: " + e.getMessage());
        }
    }

    // ==================== МОДЕЛИ ====================

    private static class ReportEntry {
        String id;
        String targetUuid;
        String targetName;
        String reporterUuid;
        String reporterName;
        String reason;
        long createdAt;

        ReportEntry(String id, String targetUuid, String targetName, String reporterUuid, String reporterName, String reason, long createdAt) {
            this.id = id;
            this.targetUuid = targetUuid;
            this.targetName = targetName;
            this.reporterUuid = reporterUuid;
            this.reporterName = reporterName;
            this.reason = reason;
            this.createdAt = createdAt;
        }
    }

    private static class ReportsHolder implements InventoryHolder {
        final int page;
        final Map<Integer, String> slotToReportId = new HashMap<>();

        ReportsHolder(int page) {
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private static class ActionHolder implements InventoryHolder {
        final String reportId;

        ActionHolder(String reportId) {
            this.reportId = reportId;
        }

        @Override
        public Inventory getInventory() {
            return null;
        }
    }
}
