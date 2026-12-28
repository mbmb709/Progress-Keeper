/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.gui.GuiGraphicsExtractor
 *  net.minecraft.client.gui.screens.Screen
 *  net.minecraft.client.input.KeyEvent
 *  net.minecraft.client.input.MouseButtonEvent
 *  net.minecraft.core.BlockPos
 *  net.minecraft.core.Direction
 *  net.minecraft.core.component.DataComponents
 *  net.minecraft.core.particles.ParticleOptions
 *  net.minecraft.core.particles.ParticleTypes
 *  net.minecraft.core.registries.BuiltInRegistries
 *  net.minecraft.network.chat.Component
 *  net.minecraft.world.entity.Entity
 *  net.minecraft.world.entity.EquipmentSlot
 *  net.minecraft.world.inventory.Slot
 *  net.minecraft.world.item.ItemStack
 *  net.minecraft.world.item.Items
 *  net.minecraft.world.item.component.ItemLore
 *  net.minecraft.world.level.BlockGetter
 *  net.minecraft.world.level.ClipContext
 *  net.minecraft.world.level.ClipContext$Block
 *  net.minecraft.world.level.ClipContext$Fluid
 *  net.minecraft.world.level.block.state.BlockState
 *  net.minecraft.world.level.block.state.properties.Property
 *  net.minecraft.world.phys.BlockHitResult
 *  net.minecraft.world.phys.HitResult
 *  net.minecraft.world.phys.HitResult$Type
 *  net.minecraft.world.phys.Vec3
 */
package ro.totemflip;


import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ro.totemflip.ChoiceUI;

public final class DonutTools {
    static boolean pearl;
    static boolean armor;
    static boolean market;
    static boolean redstone;
    static boolean enemyHealth;
    static int ticks;
    static int armorLimit;
    static int crop;
    static int size;
    static int recipePage;
    static String armorStatus;
    static String pearlStatus;
    static String redstoneStatus;
    static final Map<EquipmentSlot, Integer> lastWarnings;
    static final Map<String, Quote> buy;
    static final Map<String, Quote> sell;
    static final long EXPIRY = 1800000L;
    static Object currentLevel;
    static String lastMarketTitle;
    static final Pattern MONEY;
    static final List<Recipe> recipes;

    static Recipe r(String string, int n, Object ... objectArray) {
        LinkedHashMap<String, Integer> linkedHashMap = new LinkedHashMap<String, Integer>();
        for (int n2 = 0; n2 < objectArray.length; n2 = (int)((byte)(n2 + 2))) {
            linkedHashMap.put((String)objectArray[n2], (Integer)objectArray[n2 + 1]);
        }
        return new Recipe(string, n, Map.copyOf(linkedHashMap));
    }

    static void tick(Minecraft minecraft) {
        RespawnAnchorMiner.tick(minecraft);
        block16: {
            if (minecraft.player != null && minecraft.level != null) {
                if (currentLevel != minecraft.level) {
                    currentLevel = minecraft.level;
                    lastWarnings.clear();
                    redstoneStatus = "";
                    pearlStatus = "";
                    armorStatus = "";
                }
                ++ticks;
                try {
                    String string2;
                    if (market && ticks % 10 == 0) {
                        DonutTools.capture(minecraft);
                    }
                    if (armor && ticks % 10 == 0) {
                        DonutTools.armorCheck(minecraft);
                    } else if (!armor) {
                        armorStatus = "";
                    }
                    if (pearl && ticks % 4 == 0 && minecraft.gui.screen() == null) {
                        DonutTools.pearlPreview(minecraft);
                    } else if (!pearl) {
                        pearlStatus = "";
                    }
                    if (redstone && ticks % 6 == 0 && minecraft.gui.screen() == null) {
                        DonutTools.debug(minecraft);
                    } else if (!redstone) {
                        redstoneStatus = "";
                    }
                    if (ticks % 10 == 0 && minecraft.gui.screen() == null && !(string2 = String.join((CharSequence)"  |  ", List.of(armorStatus, pearlStatus, redstoneStatus).stream().filter(string -> !string.isBlank()).toList())).isBlank()) {
                        minecraft.gui.hud.setOverlayMessage((Component)Component.literal((String)string2), false);
                    }
                    break block16;
                }
                catch (RuntimeException runtimeException) {
                    if (ticks % 100 == 0) {
                        System.err.println("[DonutTools] " + String.valueOf(runtimeException));
                    }
                    break block16;
                }
            }
            currentLevel = null;
            lastWarnings.clear();
        }
    }

    static void armorCheck(Minecraft minecraft) {
        EquipmentSlot[] equipmentSlotArray = new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        ArrayList<String> arrayList = new ArrayList<>();
        for (EquipmentSlot equipmentSlot : equipmentSlotArray) {
            ItemStack itemStack = minecraft.player.getItemBySlot(equipmentSlot);
            if (!itemStack.isEmpty() && itemStack.isDamageableItem()) {
                int n = Math.max(0, itemStack.getMaxDamage() - itemStack.getDamageValue());
                int n2 = 100 * n / Math.max(1, itemStack.getMaxDamage());
                if (n2 <= armorLimit) {
                    int n3;
                    arrayList.add(equipmentSlot.name() + " " + n2 + "%");
                    int n4 = n3 = n2 <= 5 ? 2 : 1;
                    if (lastWarnings.getOrDefault(equipmentSlot, 0) >= n3) continue;
                    minecraft.gui.hud.getChat().addClientSystemMessage((Component)Component.literal((String)("[Armor Alert] " + itemStack.getHoverName().getString() + ": " + n + " / " + itemStack.getMaxDamage() + " (" + n2 + "%)")));
                    lastWarnings.put(equipmentSlot, n3);
                    continue;
                }
                lastWarnings.remove(equipmentSlot);
                continue;
            }
            lastWarnings.remove(equipmentSlot);
        }
        armorStatus = arrayList.isEmpty() ? "" : "ARMOR: " + String.join((CharSequence)", ", arrayList);
    }

    static void pearlPreview(Minecraft minecraft) {
        if (!minecraft.player.getMainHandItem().is(Items.ENDER_PEARL) && !minecraft.player.getOffhandItem().is(Items.ENDER_PEARL)) {
            pearlStatus = "";
        } else {
            Vec3 vec3;
            Vec3 vec32 = vec3 = minecraft.player.getEyePosition().add(0.0, -0.1, 0.0);
            Vec3 vec33 = minecraft.player.getDeltaMovement();
            Vec3 vec34 = minecraft.player.getLookAngle().scale(1.5).add(vec33.x, minecraft.player.onGround() ? 0.0 : vec33.y, vec33.z);
            for (int i = 0; i < 100; ++i) {
                Vec3 vec35 = vec32.add(vec34);
                BlockPos blockPos = BlockPos.containing((double)vec35.x, (double)vec35.y, (double)vec35.z);
                if (!minecraft.level.isLoaded(blockPos)) {
                    pearlStatus = "Pearl: unloaded chunk";
                    return;
                }
                BlockHitResult blockHitResult = minecraft.level.clip(new ClipContext(vec32, vec35, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, (Entity)minecraft.player));
                if (blockHitResult.getType() == HitResult.Type.BLOCK) {
                    Vec3 vec36 = blockHitResult.getLocation();
                    minecraft.level.addParticle((ParticleOptions)ParticleTypes.HAPPY_VILLAGER, vec36.x, vec36.y, vec36.z, 0.0, 0.0, 0.0);
                    pearlStatus = String.format(Locale.ROOT, "Pearl ~%.0f blocks: %d %d %d", vec3.distanceTo(vec36), (int)Math.floor(vec36.x), (int)Math.floor(vec36.y), (int)Math.floor(vec36.z));
                    return;
                }
                if (i % 2 == 0) {
                    minecraft.level.addParticle((ParticleOptions)ParticleTypes.END_ROD, vec35.x, vec35.y, vec35.z, 0.0, 0.0, 0.0);
                }
                double d = minecraft.level.getBlockState(blockPos).getFluidState().isEmpty() ? 0.99 : 0.8;
                vec32 = vec35;
                vec34 = vec34.scale(d).add(0.0, -0.03, 0.0);
            }
            pearlStatus = "Pearl: no block impact in preview";
        }
    }

    static void debug(Minecraft minecraft) {
        BlockHitResult blockHitResult;
        HitResult hitResult = minecraft.hitResult;
        if (hitResult instanceof BlockHitResult && (blockHitResult = (BlockHitResult)hitResult).getType() == HitResult.Type.BLOCK) {
            boolean bl;
            BlockPos hitPos = blockHitResult.getBlockPos();
            BlockState blockState = minecraft.level.getBlockState(hitPos);
            String string = BuiltInRegistries.BLOCK.getKey(blockState.getBlock()).getPath();
            ArrayList<String> arrayList = new ArrayList<>();
            for (Property property22 : blockState.getProperties()) {
                String object = property22.getName();
                if (!Set.of("power", "powered", "lit", "facing", "delay", "locked", "triggered", "extended", "mode", "enabled").contains(object)) continue;
                arrayList.add(object + "=" + String.valueOf(blockState.getValue(property22)));
            }
            int n = 0;
            Direction strongest = null;
            for (Direction direction : Direction.values()) {
                int n2;
                BlockPos blockPos = hitPos.relative(direction);
                if (!minecraft.level.isLoaded(blockPos) || (n2 = minecraft.level.getBlockState(blockPos).getSignal((BlockGetter)minecraft.level, blockPos, direction)) <= n) continue;
                n = n2;
                strongest = direction;
            }
            boolean bl2 = bl = blockState.isSignalSource() || string.contains("redstone") || string.contains("repeater") || string.contains("comparator") || string.contains("piston") || string.contains("observer") || !arrayList.isEmpty();
            redstoneStatus = bl ? "RS " + string + (String)(arrayList.isEmpty() ? "" : " " + String.join((CharSequence)" ", arrayList)) + " IN:" + n + (String)(strongest == null ? "" : " " + strongest.name()) : "";
        } else {
            redstoneStatus = "";
        }
    }

    static void capture(Minecraft minecraft) {
        Screen screen = minecraft.gui.screen();
        if (screen != null && minecraft.player.containerMenu != minecraft.player.inventoryMenu) {
            boolean bl;
            String string2 = screen.getTitle().getString().toLowerCase(Locale.ROOT);
            boolean bl2 = string2.contains("auction") || string2.startsWith("ah ") || string2.equals("ah");
            boolean bl3 = bl = string2.contains("order") && !string2.contains("your") && !string2.contains("create") && !string2.contains("confirm") && !string2.contains("review");
            if (bl2 || bl) {
                ItemStack itemStack;
                lastMarketTitle = string2;
                HashMap<String, Double> hashMap = new HashMap<>();
                for (Slot slot : minecraft.player.containerMenu.slots) {
                    ItemLore itemLore;
                    if (slot.container == minecraft.player.getInventory() || (itemStack = slot.getItem()).isEmpty() || (itemLore = (ItemLore)itemStack.get(DataComponents.LORE)) == null) continue;
                    double d2 = -1.0;
                    for (Component component : itemLore.lines()) {
                        Matcher matcher;
                        String string3 = component.getString().toLowerCase(Locale.ROOT);
                        if (string3.contains("tax") || string3.contains("total paid") || string3.contains("fee") || string3.contains("balance")) continue;
                        boolean bl4 = string3.contains("each") || string3.contains("per item") || string3.contains("/item") || string3.contains("unit price");
                        boolean bl5 = string3.contains("price") || string3.contains("buy") || string3.contains("sell") || string3.strip().startsWith("$");
                        if (!bl5 || bl && !bl4 || !(matcher = MONEY.matcher(string3)).find()) continue;
                        try {
                            double d3;
                            String string4;
                            double d4 = Double.parseDouble(matcher.group(1).replace(",", ""));
                            if (!((d3 = d4 * (switch (string4 = matcher.group(2).toLowerCase(Locale.ROOT)) {
                                case "k" -> 1000.0;
                                case "m" -> 1000000.0;
                                case "b" -> 1.0E9;
                                default -> 1.0;
                            })) > 0.0) || !Double.isFinite(d3)) continue;
                            d2 = bl2 && !bl4 ? d3 / (double)Math.max(1, itemStack.getCount()) : d3;
                            break;
                        }
                        catch (NumberFormatException numberFormatException) {
                        }
                    }
                    if (d2 <= 0.0) continue;
                    String string5 = BuiltInRegistries.ITEM.getKey(itemStack.getItem()).getPath();
                    hashMap.merge(string5, d2, bl2 ? Math::min : Math::max);
                }
                long l = System.currentTimeMillis();
                Map<String, Quote> marketMap = bl2 ? buy : sell;
                hashMap.forEach((string, d) -> marketMap.put(string, new Quote(d, l)));
            }
        } else {
            lastMarketTitle = "";
        }
    }

    static Quote fresh(Map<String, Quote> map, String string) {
        Quote quote = map.get(string);
        return quote != null && System.currentTimeMillis() - quote.at <= 1800000L ? quote : null;
    }

    static List<Profit> profits() {
        ArrayList<Profit> arrayList = new ArrayList<Profit>();
        for (Recipe recipe : recipes) {
            boolean bl;
            double d = 0.0;
            boolean bl2 = true;
            for (Map.Entry<String, Integer> entry : recipe.inputs.entrySet()) {
                Quote quote = DonutTools.fresh(buy, entry.getKey());
                if (quote == null) {
                    bl2 = false;
                    break;
                }
                d += quote.price * (double)entry.getValue().intValue();
            }
            Quote output = DonutTools.fresh(sell, recipe.out);
            bl = output != null;
            if (output == null) {
                output = DonutTools.fresh(buy, recipe.out);
            }
            if (!bl2 || output == null) continue;
            double d2 = output.price * (double)recipe.count * (bl ? 1.0 : 0.98);
            arrayList.add(new Profit(recipe, d, d2, d2 - d, bl));
        }
        arrayList.sort(Comparator.comparingDouble(Profit::value).reversed());
        return arrayList;
    }

    static String money(double d) {
        return String.format(Locale.ROOT, "%,.0f", d);
    }

    static String pretty(String string) {
        return string.replace('_', ' ');
    }

    static {
        market = true;
        enemyHealth = true;
        armorLimit = 20;
        crop = 0;
        size = 1;
        recipePage = 0;
        armorStatus = "";
        pearlStatus = "";
        redstoneStatus = "";
        lastWarnings = new EnumMap<EquipmentSlot, Integer>(EquipmentSlot.class);
        buy = new HashMap<String, Quote>();
        sell = new HashMap<String, Quote>();
        lastMarketTitle = "";
        MONEY = Pattern.compile("(?i)\\$\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*([kmb]?)\\b");
        recipes = List.of(DonutTools.r("netherite_ingot", 1, "netherite_scrap", 4, "gold_ingot", 4), DonutTools.r("iron_block", 1, "iron_ingot", 9), DonutTools.r("gold_block", 1, "gold_ingot", 9), DonutTools.r("diamond_block", 1, "diamond", 9), DonutTools.r("emerald_block", 1, "emerald", 9), DonutTools.r("coal_block", 1, "coal", 9), DonutTools.r("redstone_block", 1, "redstone", 9), DonutTools.r("lapis_block", 1, "lapis_lazuli", 9), DonutTools.r("quartz_block", 1, "quartz", 4), DonutTools.r("glowstone", 1, "glowstone_dust", 4), DonutTools.r("bone_meal", 3, "bone", 1), DonutTools.r("paper", 3, "sugar_cane", 3), DonutTools.r("sugar", 1, "sugar_cane", 1), DonutTools.r("bread", 1, "wheat", 3), DonutTools.r("hay_block", 1, "wheat", 9), DonutTools.r("slime_block", 1, "slime_ball", 9), DonutTools.r("honey_block", 1, "honey_bottle", 4), DonutTools.r("chest", 1, "oak_planks", 8), DonutTools.r("hopper", 1, "iron_ingot", 5, "chest", 1), DonutTools.r("piston", 1, "oak_planks", 3, "cobblestone", 4, "iron_ingot", 1, "redstone", 1), DonutTools.r("sticky_piston", 1, "piston", 1, "slime_ball", 1), DonutTools.r("observer", 1, "cobblestone", 6, "redstone", 2, "quartz", 1), DonutTools.r("dispenser", 1, "cobblestone", 7, "bow", 1, "redstone", 1), DonutTools.r("dropper", 1, "cobblestone", 7, "redstone", 1), DonutTools.r("repeater", 1, "stone", 3, "redstone", 1, "redstone_torch", 2), DonutTools.r("redstone_torch", 1, "stick", 1, "redstone", 1), DonutTools.r("rail", 16, "iron_ingot", 6, "stick", 1), DonutTools.r("powered_rail", 6, "gold_ingot", 6, "stick", 1, "redstone", 1), DonutTools.r("firework_rocket", 3, "paper", 1, "gunpowder", 1), DonutTools.r("tnt", 1, "gunpowder", 5, "sand", 4), DonutTools.r("sea_lantern", 1, "prismarine_shard", 4, "prismarine_crystals", 5));
    }

    record Recipe(String out, int count, Map<String, Integer> inputs) {
    }

    record Quote(double price, long at) {
    }

    record Profit(Recipe recipe, double cost, double payout, double value, boolean order) {
    }

    public static class ToolsScreen
    extends Screen {
        final int page;
        int left;
        int top;
        int w;
        int h;

        public ToolsScreen(int n) {
            super((Component)Component.literal((String)"Donut Tools 1.9.10"));
            this.page = n;
        }

        void open(int n) {
            Minecraft.getInstance().gui.setScreen((Screen)new ToolsScreen(n));
        }

        public boolean isPauseScreen() {
            return false;
        }

        public boolean keyPressed(KeyEvent keyEvent) {
            if (RespawnAnchorMiner.binding) { RespawnAnchorMiner.bind(keyEvent.key()); return true; }
            if (keyEvent.key() == 41) {
                this.onClose();
                return true;
            }
            return keyEvent.key() != 43 && keyEvent.key() != 42 ? super.keyPressed(keyEvent) : true;
        }

        String[] labels() {
            return new String[]{"Netherite Ingot Flip", "Valuable Finder", "Pearl Trajectory", "Armor Alert", "Crafting Profit Finder", "AI Farm Designer", "Redstone Debugger", "Enemy Health (Overhead)", "Respawn Anchor Miner"};
        }

        String[] states() {
            return new String[]{ChoiceUI.flipRunning() ? "ACTIVE" : "OFF", ChoiceUI.mode() == 2 ? "ACTIVE" : "OFF", pearl ? "ON" : "OFF", armor ? "ON" : "OFF", market ? "SCAN ON" : "SCAN OFF", "OPEN", redstone ? "ON" : "OFF", enemyHealth ? "ON" : "OFF", RespawnAnchorMiner.running ? "RUNNING" : RespawnAnchorMiner.enabled ? "ON" : "OFF"};
        }

        void title(GuiGraphicsExtractor guiGraphicsExtractor, String string) {
            guiGraphicsExtractor.centeredText(this.font, string, this.width / 2, this.top + 9, -1);
        }

        void row(GuiGraphicsExtractor guiGraphicsExtractor, int n, String string, String string2, int n2, int n3) {
            this.row(guiGraphicsExtractor, n, string, string2, n2, n3, 20);
        }

        void row(GuiGraphicsExtractor guiGraphicsExtractor, int n, String string, String string2, int n2, int n3, int n4) {
            boolean bl = n2 >= this.left + 8 && n2 < this.left + this.w - 8 && n3 >= n && n3 < n + n4;
            guiGraphicsExtractor.fill(this.left + 8, n, this.left + this.w - 8, n + n4, bl ? -13217687 : -14535611);
            guiGraphicsExtractor.text(this.font, string, this.left + 14, n + (n4 - 8) / 2, -1);
            int n5 = this.left + this.w - 14 - this.font.width(string2);
            guiGraphicsExtractor.text(this.font, string2, n5, n + (n4 - 8) / 2, !string2.equals("OFF") && !string2.equals("SCAN OFF") ? -7343956 : -24930);
        }

        void line(GuiGraphicsExtractor guiGraphicsExtractor, int n, String string, int n2) {
            guiGraphicsExtractor.text(this.font, string, this.left + 12, n, n2);
        }

        public void extractRenderState(GuiGraphicsExtractor guiGraphicsExtractor) {
            int n = guiGraphicsExtractor.mouseX();
            int n2 = guiGraphicsExtractor.mouseY();
            float f = guiGraphicsExtractor.partialTicks();
            this.w = Math.min(440, this.width - 16);
            this.h = Math.min(244, this.height - 12);
            this.left = (this.width - this.w) / 2;
            this.top = (this.height - this.h) / 2;
            guiGraphicsExtractor.fill(this.left, this.top, this.left + this.w, this.top + this.h, -300802775);
            guiGraphicsExtractor.outline(this.left, this.top, this.w, this.h, -12163199);
            if (this.page == 0) {
                this.title(guiGraphicsExtractor, "DONUT TOOLS 1.9.10  |  9 TOOLS");
                String[] stringArray = this.labels();
                String[] stringArray2 = this.states();
                for (int i = 0; i < stringArray.length; ++i) {
                    this.row(guiGraphicsExtractor, this.top + 25 + i * 19, stringArray[i], stringArray2[i], n, n2, 18);
                }
                this.line(guiGraphicsExtractor, this.top + 199, "Click here to bind Anchor Miner key", -5454633);
                this.line(guiGraphicsExtractor, this.top + 212, "Armor warning threshold: " + armorLimit + "% (click to change)", -5454633);
                this.line(guiGraphicsExtractor, this.top + 225, "Anchor key: " + (RespawnAnchorMiner.key == 13 ? "J" : Integer.toString(RespawnAnchorMiner.key)) + (RespawnAnchorMiner.binding ? " (press key, Esc cancel)" : ""), -5454633);
            } else if (this.page == 1) {
                this.title(guiGraphicsExtractor, "CRAFTING PROFIT FINDER");
                this.row(guiGraphicsExtractor, this.top + 25, "Market capture: open /ah and /order listings", market ? "ON" : "OFF", n, n2);
                List<Profit> list = DonutTools.profits();
                this.line(guiGraphicsExtractor, this.top + 50, "Known prices: " + buy.size() + " AH / " + sell.size() + " orders  |  " + list.size() + " recipes", -5454633);
                this.line(guiGraphicsExtractor, this.top + 64, "Profit/craft; AH estimates include 2% fee.", -5454633);
                int n3 = Math.min(recipePage * 6, Math.max(0, (list.size() - 1) / 6 * 6));
                recipePage = n3 / 6;
                if (list.isEmpty()) {
                    this.line(guiGraphicsExtractor, this.top + 85, "No complete recipe prices yet.", -1);
                    this.line(guiGraphicsExtractor, this.top + 99, "Open /ah <material> then /ah or /order <output>.", -5454633);
                    this.line(guiGraphicsExtractor, this.top + 113, "Only recent, explicitly priced listings are used.", -5454633);
                }
                for (int i = 0; i < 6 && n3 + i < list.size(); ++i) {
                    Profit profit = list.get(n3 + i);
                    this.line(guiGraphicsExtractor, this.top + 80 + i * 16, DonutTools.pretty(profit.recipe.out) + " x" + profit.recipe.count + "  " + (profit.value >= 0.0 ? "+" : "") + DonutTools.money(profit.value) + "  " + (profit.order ? "ORDER" : "AH EST"), profit.value > 0.0 ? -7343956 : -24930);
                }
                this.row(guiGraphicsExtractor, this.top + 183, "Next page / click to cycle", recipePage + 1 + "/" + Math.max(1, (list.size() + 5) / 6), n, n2);
                this.row(guiGraphicsExtractor, this.top + 208, "Back", "TAB", n, n2);
            } else if (this.page == 2) {
                this.title(guiGraphicsExtractor, "AI FARM DESIGNER  |  LOCAL PLANNER");
                String[] stringArray = new String[]{"Wheat / carrots / potatoes", "Sugar cane", "Cactus"};
                this.row(guiGraphicsExtractor, this.top + 25, "Crop: " + stringArray[crop], "CHANGE", n, n2);
                this.row(guiGraphicsExtractor, this.top + 48, "Modules: " + size, "CHANGE", n, n2);
                String[] stringArray3 = ToolsScreen.farmPlan(crop, size);
                for (int i = 0; i < stringArray3.length; ++i) {
                    this.line(guiGraphicsExtractor, this.top + 77 + i * 14, stringArray3[i], i == 0 ? -7343956 : -2168076);
                }
                this.row(guiGraphicsExtractor, this.top + 183, "Copy materials & layout to clipboard", "COPY", n, n2);
                this.row(guiGraphicsExtractor, this.top + 208, "Back", "TAB", n, n2);
            }
        }

        static String[] farmPlan(int n, int n2) {
            String[] stringArray;
            switch (n) {
                case 0: {
                    String[] stringArray2 = new String[6];
                    stringArray2[0] = "Hydrated 9x9 crop tile, repeat " + n2 + " times";
                    stringArray2[1] = "80 farmland + 1 center water per tile";
                    stringArray2[2] = "Materials: " + 80 * n2 + " dirt/seeds, " + n2 + " water sources";
                    stringArray2[3] = "Layout: 4 rows field / center water / 4 rows field";
                    stringArray2[4] = "Light the tile; harvest and replant manually.";
                    stringArray = stringArray2;
                    stringArray2[5] = "Footprint " + 81 * n2 + " blocks (excluding paths).";
                    break;
                }
                case 1: {
                    String[] stringArray3 = new String[6];
                    stringArray3[0] = "9x9 cane tile, repeat " + n2 + " times";
                    stringArray3[1] = "W S S W S S W S W  (W water, S soil)";
                    stringArray3[2] = "Every row is 9 blocks long.";
                    stringArray3[3] = "Materials: " + 45 * n2 + " sand/dirt & cane, " + 36 * n2 + " water cells";
                    stringArray3[4] = "Ensure every cane has adjacent water.";
                    stringArray = stringArray3;
                    stringArray3[5] = "Harvest upper two blocks, keep the base.";
                    break;
                }
                default: {
                    String[] stringArray4 = new String[6];
                    stringArray4[0] = "9x9 cactus tile, repeat " + n2 + " times";
                    stringArray4[1] = "C . C . C . C . C / alternate empty rows";
                    stringArray4[2] = "Materials: " + 25 * n2 + " sand & cactus";
                    stringArray4[3] = "Keep all four sides free; add collection below.";
                    stringArray4[4] = "Footprint " + 81 * n2 + " blocks (excluding storage).";
                    stringArray = stringArray4;
                    stringArray4[5] = "Server growth and limits affect output.";
                }
            }
            return stringArray;
        }

        public boolean mouseClicked(MouseButtonEvent mouseButtonEvent, boolean bl) {
            if (mouseButtonEvent.isLeftMouse() && !(mouseButtonEvent.x() < (double)(this.left + 8)) && !(mouseButtonEvent.x() > (double)(this.left + this.w - 8))) {
                int n = (int)mouseButtonEvent.y() - this.top;
                if (this.page == 0) {
                    int n2 = (n - 25) / 19;
                    if (n >= 25 && n < 196) {
                        switch (n2) {
                            case 0: {
                                ChoiceUI.toggleFlip(Minecraft.getInstance());
                                break;
                            }
                            case 1: {
                                ChoiceUI.toggleFinder(Minecraft.getInstance());
                                break;
                            }
                            case 2: {
                                pearl = !pearl;
                                break;
                            }
                            case 3: {
                                armor = !armor;
                                lastWarnings.clear();
                                break;
                            }
                            case 4: {
                                this.open(1);
                                break;
                            }
                            case 5: {
                                this.open(2);
                                break;
                            }
                            case 6: {
                                redstone = !redstone;
                                break;
                            }
                            case 7: {
                                enemyHealth = !enemyHealth;
                                break;
                            }
                            case 8: { RespawnAnchorMiner.toggleEnabled(Minecraft.getInstance()); break; }
                        }
                        return true;
                    }
                    if (n >= 199 && n < 211) { RespawnAnchorMiner.binding = true; return true; }
                    if (n >= 212 && n <= 224) {
                        armorLimit = armorLimit == 10 ? 20 : (armorLimit == 20 ? 30 : (armorLimit == 30 ? 40 : 10));
                        lastWarnings.clear();
                        return true;
                    }
                }
                if (this.page == 1) {
                    if (n >= 25 && n < 45) {
                        market = !market;
                        return true;
                    }
                    if (n >= 183 && n < 203) {
                        recipePage = (recipePage + 1) % Math.max(1, (DonutTools.profits().size() + 5) / 6);
                        return true;
                    }
                    if (n >= 208 && n < 228) {
                        this.open(0);
                        return true;
                    }
                }
                if (this.page == 2) {
                    if (n >= 25 && n < 45) {
                        crop = (crop + 1) % 3;
                        return true;
                    }
                    if (n >= 48 && n < 68) {
                        size = size == 8 ? 1 : size * 2;
                        return true;
                    }
                    if (n >= 183 && n < 203) {
                        Minecraft.getInstance().keyboardHandler.setClipboard(String.join((CharSequence)"\n", ToolsScreen.farmPlan(crop, size)));
                        return true;
                    }
                    if (n >= 208 && n < 228) {
                        this.open(0);
                        return true;
                    }
                }
                return super.mouseClicked(mouseButtonEvent, bl);
            }
            return super.mouseClicked(mouseButtonEvent, bl);
        }
    }
}

