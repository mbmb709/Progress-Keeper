package ro.totemflip;

import java.util.*;
import java.util.regex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import org.lwjgl.glfw.GLFW;

public final class DonutTools {
    static boolean pearl, armor, market=true, redstone, enemyHealth=true;
    static int ticks, armorLimit=20, crop=0, size=1, recipePage=0;
    static String armorStatus="", pearlStatus="", redstoneStatus="";
    static final Map<EquipmentSlot,Integer> lastWarnings=new EnumMap<>(EquipmentSlot.class);
    static final Map<String,Quote> buy=new HashMap<>(), sell=new HashMap<>();
    static final long EXPIRY=30*60*1000L;
    static Object currentLevel;
    static String lastMarketTitle="";
    static final Pattern MONEY=Pattern.compile("(?i)\\$\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*([kmb]?)\\b");
    record Quote(double price,long at){}
    record Recipe(String out,int count, Map<String,Integer> inputs){}
    record Profit(Recipe recipe,double cost,double payout,double value,boolean order){}
    static Recipe r(String out,int count,Object... ingredients){
        Map<String,Integer> map=new LinkedHashMap<>(); for(int i=0;i<ingredients.length;i+=2)map.put((String)ingredients[i],(Integer)ingredients[i+1]);
        return new Recipe(out,count,Map.copyOf(map));
    }
    static final List<Recipe> recipes=List.of(
        r("netherite_ingot",1,"netherite_scrap",4,"gold_ingot",4),r("iron_block",1,"iron_ingot",9),r("gold_block",1,"gold_ingot",9),
        r("diamond_block",1,"diamond",9),r("emerald_block",1,"emerald",9),r("coal_block",1,"coal",9),r("redstone_block",1,"redstone",9),
        r("lapis_block",1,"lapis_lazuli",9),r("quartz_block",1,"quartz",4),r("glowstone",1,"glowstone_dust",4),r("bone_meal",3,"bone",1),
        r("paper",3,"sugar_cane",3),r("sugar",1,"sugar_cane",1),r("bread",1,"wheat",3),r("hay_block",1,"wheat",9),
        r("slime_block",1,"slime_ball",9),r("honey_block",1,"honey_bottle",4),r("chest",1,"oak_planks",8),r("hopper",1,"iron_ingot",5,"chest",1),
        r("piston",1,"oak_planks",3,"cobblestone",4,"iron_ingot",1,"redstone",1),r("sticky_piston",1,"piston",1,"slime_ball",1),
        r("observer",1,"cobblestone",6,"redstone",2,"quartz",1),r("dispenser",1,"cobblestone",7,"bow",1,"redstone",1),
        r("dropper",1,"cobblestone",7,"redstone",1),r("repeater",1,"stone",3,"redstone",1,"redstone_torch",2),
        r("redstone_torch",1,"stick",1,"redstone",1),r("rail",16,"iron_ingot",6,"stick",1),r("powered_rail",6,"gold_ingot",6,"stick",1,"redstone",1),
        r("firework_rocket",3,"paper",1,"gunpowder",1),r("tnt",1,"gunpowder",5,"sand",4),r("sea_lantern",1,"prismarine_shard",4,"prismarine_crystals",5));

    static void tick(Minecraft mc){
        if(mc.player==null||mc.level==null){currentLevel=null;lastWarnings.clear();return;}
        if(currentLevel!=mc.level){currentLevel=mc.level;lastWarnings.clear();armorStatus=pearlStatus=redstoneStatus="";}
        ticks++;
        try{
            if(market && ticks%10==0)capture(mc);
            if(armor && ticks%10==0)armorCheck(mc);else if(!armor)armorStatus="";
            if(pearl && ticks%4==0 && mc.gui.screen()==null)pearlPreview(mc);else if(!pearl)pearlStatus="";
            if(redstone && ticks%6==0 && mc.gui.screen()==null)debug(mc);else if(!redstone)redstoneStatus="";
            if(ticks%10==0 && mc.gui.screen()==null){String status=String.join("  |  ",List.of(armorStatus,pearlStatus,redstoneStatus).stream().filter(x->!x.isBlank()).toList());
                if(!status.isBlank())mc.gui.hud.setOverlayMessage(Component.literal(status),false);}
        }catch(RuntimeException e){ if(ticks%100==0)System.err.println("[DonutTools] "+e); }
    }
    static void armorCheck(Minecraft mc){
        EquipmentSlot[] slots={EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET};
        List<String> warning=new ArrayList<>();
        for(EquipmentSlot slot:slots){ItemStack st=mc.player.getItemBySlot(slot);if(st.isEmpty()||!st.isDamageableItem()){lastWarnings.remove(slot);continue;}
            int durability=Math.max(0,st.getMaxDamage()-st.getDamageValue());int pct=100*durability/Math.max(1,st.getMaxDamage());
            if(pct<=armorLimit){warning.add(slot.name()+" "+pct+"%");int tier=pct<=5?2:1;if(lastWarnings.getOrDefault(slot,0)<tier){
                    mc.gui.hud.getChat().addClientSystemMessage(Component.literal("[Armor Alert] "+st.getHoverName().getString()+": "+durability+" / "+st.getMaxDamage()+" ("+pct+"%)"));lastWarnings.put(slot,tier);}}
            else lastWarnings.remove(slot);
        }
        armorStatus=warning.isEmpty()?"":"ARMOR: "+String.join(", ",warning);
    }
    static void pearlPreview(Minecraft mc){
        if(!mc.player.getMainHandItem().is(Items.ENDER_PEARL)&&!mc.player.getOffhandItem().is(Items.ENDER_PEARL)){pearlStatus="";return;}
        Vec3 start=mc.player.getEyePosition().add(0,-0.1,0);Vec3 pos=start;
        Vec3 movement=mc.player.getDeltaMovement();Vec3 motion=mc.player.getLookAngle().scale(1.5).add(movement.x,mc.player.onGround()?0:movement.y,movement.z);
        for(int i=0;i<100;i++){
            Vec3 next=pos.add(motion);BlockPos bp=BlockPos.containing(next.x,next.y,next.z);
            if(!mc.level.isLoaded(bp)){pearlStatus="Pearl: unloaded chunk";return;}
            var hit=mc.level.clip(new ClipContext(pos,next,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
            if(hit.getType()==HitResult.Type.BLOCK){Vec3 p=hit.getLocation();mc.level.addParticle(ParticleTypes.HAPPY_VILLAGER,p.x,p.y,p.z,0,0,0);
                pearlStatus=String.format(Locale.ROOT,"Pearl ~%.0f blocks: %d %d %d",start.distanceTo(p),(int)Math.floor(p.x),(int)Math.floor(p.y),(int)Math.floor(p.z));return;}
            if(i%2==0)mc.level.addParticle(ParticleTypes.END_ROD,next.x,next.y,next.z,0,0,0);
            double drag=mc.level.getBlockState(bp).getFluidState().isEmpty()?0.99:0.8;pos=next;motion=motion.scale(drag).add(0,-0.03,0);
        } pearlStatus="Pearl: no block impact in preview";
    }
    static void debug(Minecraft mc){
        if(!(mc.hitResult instanceof BlockHitResult hit)||hit.getType()!=HitResult.Type.BLOCK){redstoneStatus="";return;}
        BlockPos p=hit.getBlockPos();BlockState state=mc.level.getBlockState(p);String name=BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        List<String> props=new ArrayList<>();for(var property:state.getProperties()){
            String n=property.getName();if(Set.of("power","powered","lit","facing","delay","locked","triggered","extended","mode","enabled").contains(n))props.add(n+"="+state.getValue(property));
        }
        int max=0;Direction strongest=null;for(Direction d:Direction.values()){
            BlockPos neighbor=p.relative(d);if(!mc.level.isLoaded(neighbor))continue;int signal=mc.level.getBlockState(neighbor).getSignal(mc.level,neighbor,d);
            if(signal>max){max=signal;strongest=d;}
        }
        boolean red=state.isSignalSource()||name.contains("redstone")||name.contains("repeater")||name.contains("comparator")||name.contains("piston")||name.contains("observer")||!props.isEmpty();
        redstoneStatus=red?"RS "+ name + (props.isEmpty()?"":" "+String.join(" ",props))+" IN:"+max+(strongest==null?"":" "+strongest.name()):"";
    }
    static void capture(Minecraft mc){
        Screen screen=mc.gui.screen();if(screen==null||mc.player.containerMenu==mc.player.inventoryMenu){lastMarketTitle="";return;}
        String title=screen.getTitle().getString().toLowerCase(Locale.ROOT);
        boolean ah=title.contains("auction")||title.startsWith("ah ")||title.equals("ah");boolean orders=title.contains("order")&&!title.contains("your")&&!title.contains("create")&&!title.contains("confirm")&&!title.contains("review");
        if(!ah&&!orders)return;lastMarketTitle=title;
        Map<String,Double> snapshot=new HashMap<>();
        for(var slot:mc.player.containerMenu.slots){if(slot.container==mc.player.getInventory())continue;ItemStack stack=slot.getItem();if(stack.isEmpty())continue;
            var lore=stack.get(DataComponents.LORE);if(lore==null)continue;double value=-1;
            for(var c:lore.lines()){
                String line=c.getString().toLowerCase(Locale.ROOT);if(line.contains("tax")||line.contains("total paid")||line.contains("fee")||line.contains("balance"))continue;
                boolean unit=line.contains("each")||line.contains("per item")||line.contains("/item")||line.contains("unit price");
                boolean indicated=line.contains("price")||line.contains("buy")||line.contains("sell")||line.strip().startsWith("$");
                if(!indicated||orders&&!unit)continue;
                Matcher m=MONEY.matcher(line);if(!m.find())continue;
                try{double v=Double.parseDouble(m.group(1).replace(",",""))*switch(m.group(2).toLowerCase(Locale.ROOT)){case "k"->1e3;case "m"->1e6;case "b"->1e9;default->1;};
                    if(v>0 && Double.isFinite(v)){value=ah&&!unit?v/Math.max(1,stack.getCount()):v;break;}}
                catch(NumberFormatException ignored){}
            }
            if(value<=0)continue;String id=BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();snapshot.merge(id,value,ah?Math::min:Math::max);
        }
        long now=System.currentTimeMillis();Map<String,Quote> target=ah?buy:sell;snapshot.forEach((id,price)->target.put(id,new Quote(price,now)));
    }
    static Quote fresh(Map<String,Quote> quotes,String id){Quote q=quotes.get(id);return q!=null&&System.currentTimeMillis()-q.at<=EXPIRY?q:null;}
    static List<Profit> profits(){
        List<Profit> result=new ArrayList<>();for(Recipe recipe:recipes){double cost=0;boolean complete=true;
            for(var in:recipe.inputs.entrySet()){Quote p=fresh(buy,in.getKey());if(p==null){complete=false;break;}cost+=p.price*in.getValue();}
            Quote outgoing=fresh(sell,recipe.out);boolean order=outgoing!=null;if(outgoing==null)outgoing=fresh(buy,recipe.out);if(complete&&outgoing!=null){double payout=outgoing.price*recipe.count*(order?1:0.98);result.add(new Profit(recipe,cost,payout,payout-cost,order));}}
        result.sort(Comparator.comparingDouble(Profit::value).reversed());return result;
    }
    static String money(double v){return String.format(Locale.ROOT,"%,.0f",v);}
    static String pretty(String id){return id.replace('_',' ');}

    public static class ToolsScreen extends Screen {
        final int page;int left,top,w,h;
        public ToolsScreen(int page){super(Component.literal("Donut Tools 1.9.2"));this.page=page;}
        void open(int page){Minecraft.getInstance().gui.setScreen(new ToolsScreen(page));}
        @Override public boolean isPauseScreen(){return false;}
        @Override public boolean keyPressed(KeyEvent event){if(event.key()==GLFW.GLFW_KEY_ESCAPE){onClose();return true;}if(event.key()==GLFW.GLFW_KEY_TAB||event.key()==GLFW.GLFW_KEY_BACKSPACE)return true;return super.keyPressed(event);}
        String[] labels(){return new String[]{"Netherite Ingot Flip","Valuable Finder","Pearl Trajectory","Armor Alert","Crafting Profit Finder","AI Farm Designer","Redstone Debugger","Enemy Health"};}
        String[] states(){return new String[]{ChoiceUI.flipRunning()?"ACTIVE":"OFF",ChoiceUI.mode()==2?"ACTIVE":"OFF",pearl?"ON":"OFF",armor?"ON":"OFF",market?"SCAN ON":"SCAN OFF","OPEN",redstone?"ON":"OFF",enemyHealth?"ON":"OFF"};}
        void title(GuiGraphicsExtractor g,String title){g.centeredText(font,title,width/2,top+9,0xFFFFFFFF);}
        void row(GuiGraphicsExtractor g,int y,String label,String right,int mx,int my){row(g,y,label,right,mx,my,20);}
        void row(GuiGraphicsExtractor g,int y,String label,String right,int mx,int my,int rh){boolean hover=mx>=left+8&&mx<left+w-8&&my>=y&&my<y+rh;
            g.fill(left+8,y,left+w-8,y+rh,hover?0xFF365069:0xFF223445);g.text(font,label,left+14,y+(rh-8)/2,0xFFFFFFFF);int x=left+w-14-font.width(right);g.text(font,right,x,y+(rh-8)/2,right.equals("OFF")||right.equals("SCAN OFF")?0xFFFF9E9E:0xFF8FF0AC);}
        void line(GuiGraphicsExtractor g,int y,String s,int color){g.text(font,s,left+12,y,color);}
        @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float delta){
            w=Math.min(440,width-16);h=Math.min(244,height-12);left=(width-w)/2;top=(height-h)/2;
            g.fill(left,top,left+w,top+h,0xEE121D29);g.outline(left,top,w,h,0xFF466781);
            if(page==0){title(g,"DONUT TOOLS 1.9.2  |  8 TOOLS");String[] names=labels(),statuses=states();for(int i=0;i<names.length;i++)row(g,top+25+i*19,names[i],statuses[i],mx,my,18);
                line(g,top+181,"TAB / Backspace: menu  |  Click: toggle / open",0xFFACC4D7);line(g,top+194,"Armor warning threshold: "+armorLimit+"% (click to change)",0xFFACC4D7);line(g,top+207,"Enemy Health: look at a player or mob.",0xFFACC4D7);}
            else if(page==1){title(g,"CRAFTING PROFIT FINDER");row(g,top+25,"Market capture: open /ah and /order listings",market?"ON":"OFF",mx,my);
                List<Profit> p=profits();line(g,top+50,"Known prices: "+buy.size()+" AH / "+sell.size()+" orders  |  "+p.size()+" recipes",0xFFACC4D7);line(g,top+64,"Profit/craft; AH estimates include 2% fee.",0xFFACC4D7);
                int start=Math.min(recipePage*6,Math.max(0,(p.size()-1)/6*6));recipePage=start/6;
                if(p.isEmpty()){line(g,top+85,"No complete recipe prices yet.",0xFFFFFFFF);line(g,top+99,"Open /ah <material> then /ah or /order <output>.",0xFFACC4D7);line(g,top+113,"Only recent, explicitly priced listings are used.",0xFFACC4D7);}
                for(int i=0;i<6&&start+i<p.size();i++){Profit q=p.get(start+i);line(g,top+80+i*16,pretty(q.recipe.out)+" x"+q.recipe.count+"  "+(q.value>=0?"+":"")+money(q.value)+"  "+(q.order?"ORDER":"AH EST"),q.value>0?0xFF8FF0AC:0xFFFF9E9E);}
                row(g,top+183,"Next page / click to cycle",(recipePage+1)+"/"+Math.max(1,(p.size()+5)/6),mx,my);row(g,top+208,"Back","TAB",mx,my);
            }else if(page==2){title(g,"AI FARM DESIGNER  |  LOCAL PLANNER");String[] crops={"Wheat / carrots / potatoes","Sugar cane","Cactus"};row(g,top+25,"Crop: "+crops[crop],"CHANGE",mx,my);row(g,top+48,"Modules: "+size,"CHANGE",mx,my);
                String[] plan=farmPlan(crop,size);for(int i=0;i<plan.length;i++)line(g,top+77+i*14,plan[i],i==0?0xFF8FF0AC:0xFFDEEAF4);
                row(g,top+183,"Copy materials & layout to clipboard","COPY",mx,my);row(g,top+208,"Back","TAB",mx,my);
            }
        }
        static String[] farmPlan(int crop,int n){return switch(crop){
            case 0->new String[]{"Hydrated 9x9 crop tile, repeat "+n+" times", "80 farmland + 1 center water per tile", "Materials: "+(80*n)+" dirt/seeds, "+n+" water sources", "Layout: 4 rows field / center water / 4 rows field", "Light the tile; harvest and replant manually.","Footprint "+(81*n)+" blocks (excluding paths)."};
            case 1->new String[]{"9x9 cane tile, repeat "+n+" times", "W S S W S S W S W  (W water, S soil)", "Every row is 9 blocks long.", "Materials: "+(45*n)+" sand/dirt & cane, "+(36*n)+" water cells", "Ensure every cane has adjacent water.","Harvest upper two blocks, keep the base."};
            default->new String[]{"9x9 cactus tile, repeat "+n+" times", "C . C . C . C . C / alternate empty rows", "Materials: "+(25*n)+" sand & cactus", "Keep all four sides free; add collection below.", "Footprint "+(81*n)+" blocks (excluding storage).", "Server growth and limits affect output."};};}
        @Override public boolean mouseClicked(MouseButtonEvent e,boolean doubleClick){if(e.button()!=0||e.x()<left+8||e.x()>left+w-8)return super.mouseClicked(e,doubleClick);int y=(int)e.y()-top;
            if(page==0){int index=(y-25)/19;if(y>=25&&y<25+8*19){switch(index){case 0->ChoiceUI.toggleFlip(Minecraft.getInstance());case 1->ChoiceUI.toggleFinder(Minecraft.getInstance());case 2->pearl=!pearl;case 3->{armor=!armor;lastWarnings.clear();}case 4->open(1);case 5->open(2);case 6->redstone=!redstone;case 7->enemyHealth=!enemyHealth;}return true;}
                if(y>=190&&y<=206){armorLimit=armorLimit==10?20:armorLimit==20?30:armorLimit==30?40:10;lastWarnings.clear();return true;}}
            if(page==1){if(y>=25&&y<45){market=!market;return true;}if(y>=183&&y<203){recipePage=(recipePage+1)%Math.max(1,(profits().size()+5)/6);return true;}if(y>=208&&y<228){open(0);return true;}}
            if(page==2){if(y>=25&&y<45){crop=(crop+1)%3;return true;}if(y>=48&&y<68){size=size==8?1:size*2;return true;}if(y>=183&&y<203){Minecraft.getInstance().keyboardHandler.setClipboard(String.join("\n",farmPlan(crop,size)));return true;}if(y>=208&&y<228){open(0);return true;}}
            return super.mouseClicked(e,doubleClick);
        }
    }
}

