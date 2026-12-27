package pl.firestar.czek;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.UUID;

/**
 * FirestarCzek - plugin do wypisywania bankowych czekow spietych z Vault.
 *
 * /czek <kwota>  - pobiera pieniadze z konta gracza i wydaje mu papierowy
 *                  "czek" (ItemStack) z zapisanym UUID w PersistentDataContainer.
 * PPM na czeku   - realizuje czek: oddaje pieniadze, zuzywa 1 sztuke przedmiotu.
 *
 * Ochrona antydupe: nie da sie czeku wrzucic do crafta, handlu z wedrownym
 * kupcem (merchant) ani stolu kartografa, a Crafter (blok 1.21) odmawia
 * craftowania, jesli w jego ekwipunku jest czek.
 */
public final class FirestarCzek extends JavaPlugin implements Listener, TabExecutor {

    private static final int MIN_AMOUNT = 1000;      // 1k
    private static final int MAX_AMOUNT = 100000;     // 100k
    private static final String DATA_FILE_NAME = "czeki.yml";
    private static final String BACKUP_FILE_NAME = "czeki.yml.bak";
    private static final String TMP_FILE_NAME = "czeki.yml.tmp";

    private Economy eco;
    private NamespacedKey klucz;
    private File plik;
    private File backup;
    private YamlConfiguration dane;

    @Override
    public void onEnable() {
        this.klucz = new NamespacedKey(this, "czek");
        this.plik = new File(getDataFolder(), DATA_FILE_NAME);
        this.backup = new File(getDataFolder(), BACKUP_FILE_NAME);
        this.dane = new YamlConfiguration();

        if (!wczytajDane()) {
            // Nawet backup zawiodl - nie ryzykujemy nadpisania/utraty czekow.
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        getServer().getPluginManager().registerEvents(this, this);
        getCommand("czek").setExecutor(this);
        getCommand("czek").setTabCompleter(this);
    }

    /**
     * Wczytuje czeki.yml. Jesli plik jest uszkodzony, probuje wczytac
     * ostatnia kopie zapasowa (czeki.yml.bak) zamiast od razu poddawac plugin.
     * Zwraca false tylko wtedy, gdy nic nie da sie bezpiecznie wczytac.
     */
    private boolean wczytajDane() {
        if (!plik.exists()) {
            return true;
        }
        try {
            dane.load(plik);
            // Udany odczyt - od razu robimy swiezy backup na wypadek
            // uszkodzenia pliku przy kolejnym starcie serwera.
            Files.copy(plik.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("Nie mozna wczytac " + DATA_FILE_NAME + ": " + e.getMessage());
        }

        if (backup.exists()) {
            try {
                dane.load(backup);
                getLogger().severe("Wczytano kopie zapasowa " + BACKUP_FILE_NAME
                        + " - sprawdz recznie oryginalny plik " + DATA_FILE_NAME + "!");
                return true;
            } catch (IOException | InvalidConfigurationException e) {
                getLogger().severe("Kopia zapasowa tez jest uszkodzona: " + e.getMessage());
            }
        }

        getLogger().severe("Nie mozna wczytac zadnej kopii czeki.yml, "
                + "plugin wylaczony zeby nie nadpisac czekow.");
        return false;
    }

    private boolean ekonomia() {
        if (eco == null) {
            var rsp = getServer().getServicesManager().getRegistration(Economy.class);
            if (rsp != null) {
                eco = rsp.getProvider();
            }
        }
        return eco != null;
    }

    private void msg(CommandSender odbiorca, String tekst) {
        odbiorca.sendMessage(kolor("&8[&a&lCZEKI&8] " + tekst));
    }

    private String kolor(String tekst) {
        return ChatColor.translateAlternateColorCodes('&', tekst);
    }

    /** Zapisuje dane.yml atomowo (plik tymczasowy + podmiana), zeby crash serwera nie zepsul pliku. */
    private boolean zapisz() {
        File tmp = new File(getDataFolder(), TMP_FILE_NAME);
        try {
            dane.save(tmp);
            Files.move(tmp.toPath(), plik.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException e) {
            getLogger().severe("Blad zapisu: " + e.getMessage());
            return false;
        }
    }

    // ---------------------------------------------------------------- //
    //  /czek <kwota>
    // ---------------------------------------------------------------- //

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player gracz)) {
            msg(sender, "&cTylko w grze.");
            return true;
        }

        if (args.length != 1) {
            msg(gracz, "&7Uzyj: &a/czek <kwota> &8(&f1k &7- &f100k&8)");
            return true;
        }

        String wejscie = args[0].toLowerCase();
        long mnoznik = 1L;
        if (wejscie.endsWith("k")) {
            mnoznik = 1000L;
            wejscie = wejscie.substring(0, wejscie.length() - 1);
        }

        if (!wejscie.matches("\\d{1,6}")) {
            msg(gracz, "&cTo nie jest poprawna kwota!");
            return true;
        }

        long kwota = Long.parseLong(wejscie) * mnoznik;

        if (kwota < MIN_AMOUNT) {
            msg(gracz, "&cMinimalna kwota to &f$" + MIN_AMOUNT + " &8(1k)");
            return true;
        }
        if (kwota > MAX_AMOUNT) {
            msg(gracz, "&cMaksymalna kwota to &f$" + MAX_AMOUNT + " &8(100k)");
            return true;
        }

        if (!ekonomia()) {
            msg(gracz, "&cBrak pluginu ekonomii pod Vault!");
            return true;
        }

        int wolnySlot = gracz.getInventory().firstEmpty();
        if (wolnySlot < 0) {
            msg(gracz, "&cNie masz miejsca w ekwipunku!");
            return true;
        }

        if (!eco.has(gracz, (double) kwota)) {
            msg(gracz, "&cNie masz tyle pieniedzy!");
            return true;
        }
        EconomyResponse pobranie = eco.withdrawPlayer(gracz, (double) kwota);
        if (!pobranie.transactionSuccess()) {
            msg(gracz, "&cNie masz tyle pieniedzy!");
            return true;
        }

        String id = UUID.randomUUID().toString();
        dane.set("czeki." + id, (int) kwota);

        if (!zapisz()) {
            // Zapis sie nie powiodl - cofamy transakcje, zeby nie stworzyc
            // pieniedzy z powietrza (albo nie zgubic ich bezpowrotnie).
            dane.set("czeki." + id, null);
            eco.depositPlayer(gracz, (double) kwota);
            msg(gracz, "&cNie udalo sie wypisac czeku.");
            return true;
        }

        ItemStack czek = new ItemStack(Material.PAPER, 1);
        ItemMeta meta = czek.getItemMeta();
        meta.setDisplayName(kolor("&a&l\u2726 CZEK BANKOWY &8\u2726 &f&l$" + kwota));
        meta.setLore(List.of(
                kolor("&8FIRESTAR.PL Bank"),
                "",
                kolor("&7Wartosc: &a$" + kwota),
                kolor("&7Wystawil: &f" + gracz.getName()),
                "",
                kolor("&e\u27a4 Kliknij PPM, aby zrealizowac")
        ));
        meta.getPersistentDataContainer().set(klucz, PersistentDataType.STRING, id);
        czek.setItemMeta(meta);

        gracz.getInventory().setItem(wolnySlot, czek);
        msg(gracz, "&aWypisano czek na &f$" + kwota);
        gracz.playSound(gracz.getLocation(), "entity.experience_orb.pickup", 1f, 1f);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("1k", "10k", "50k", "100k");
        }
        return List.of();
    }

    // ---------------------------------------------------------------- //
    //  Realizacja czeku (PPM)
    // ---------------------------------------------------------------- //

    @EventHandler
    public void uzycie(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ItemStack item = event.getItem();
        if (item == null || item.getType() != Material.PAPER) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        String id = meta.getPersistentDataContainer().get(klucz, PersistentDataType.STRING);
        if (id == null) {
            return;
        }

        event.setCancelled(true);
        Player gracz = event.getPlayer();

        if (!ekonomia()) {
            msg(gracz, "&cBrak pluginu ekonomii pod Vault!");
            return;
        }

        String sciezka = "czeki." + id;
        int kwota = dane.getInt(sciezka);
        if (kwota <= 0) {
            msg(gracz, "&cTen czek zostal juz zrealizowany!");
            return;
        }

        dane.set(sciezka, null);
        if (!zapisz()) {
            // Cofamy kasowanie wpisu, zeby czek dalej dzialal przy kolejnej probie.
            dane.set(sciezka, kwota);
            zapisz();
            msg(gracz, "&cNie udalo sie zrealizowac czeku.");
            return;
        }

        EconomyResponse wplata = eco.depositPlayer(gracz, kwota);
        if (!wplata.transactionSuccess()) {
            // Pieniadze nie wplynely - przywracamy wpis, zeby nie przepadl.
            dane.set(sciezka, kwota);
            zapisz();
            msg(gracz, "&cNie udalo sie zrealizowac czeku.");
            return;
        }

        item.setAmount(item.getAmount() - 1);
        msg(gracz, "&aZrealizowano czek na &f$" + kwota);
        gracz.playSound(gracz.getLocation(), "entity.player.levelup", 1f, 1f);
    }

    // ---------------------------------------------------------------- //
    //  Ochrona antydupe
    // ---------------------------------------------------------------- //

    private boolean czek(ItemStack item) {
        if (item == null || item.getType() != Material.PAPER) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().get(klucz, PersistentDataType.STRING) != null;
    }

    private boolean maCzek(ItemStack[] items) {
        for (ItemStack item : items) {
            if (czek(item)) {
                return true;
            }
        }
        return false;
    }

    private boolean blokowane(Inventory inv) {
        InventoryType typ = inv.getType();
        return typ == InventoryType.MERCHANT || typ == InventoryType.CARTOGRAPHY;
    }

    @EventHandler
    public void crafting(PrepareItemCraftEvent event) {
        if (maCzek(event.getInventory().getMatrix())) {
            event.getInventory().setResult(null);
        }
    }

    @EventHandler
    public void crafter(CrafterCraftEvent event) {
        Block block = event.getBlock();
        BlockState state = block.getState();
        if (state instanceof Container container && maCzek(container.getInventory().getContents())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void klik(InventoryClickEvent event) {
        if (!blokowane(event.getInventory())) {
            return;
        }
        int hotbar = event.getHotbarButton();
        if (czek(event.getCurrentItem()) || czek(event.getCursor())) {
            event.setCancelled(true);
            return;
        }
        if (hotbar >= 0) {
            HumanEntity who = event.getWhoClicked();
            if (czek(who.getInventory().getItem(hotbar))) {
                event.setCancelled(true);
                return;
            }
        }
        if (event.getClick() == ClickType.SWAP_OFFHAND) {
            HumanEntity who = event.getWhoClicked();
            if (czek(who.getInventory().getItemInOffHand())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void przeciaganie(InventoryDragEvent event) {
        if (blokowane(event.getInventory()) && czek(event.getOldCursor())) {
            event.setCancelled(true);
        }
    }
}
