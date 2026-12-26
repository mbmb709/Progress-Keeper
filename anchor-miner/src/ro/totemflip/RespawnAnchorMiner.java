package ro.totemflip;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Client-only navigation using ordinary game controls and interactions.
 * Enable only in worlds/servers that allow automation. */
public final class RespawnAnchorMiner {
    static boolean enabled, running, previousKey, binding;
    static int key = 13; // SDL keyboard scancode J, consistent with the original mod.
    static String status = "OFF";
    private static final Direction[] HORIZONTAL = {Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};
    private static final int MAX_DROP = 12, MAX_CLIMB = 4;
    private static final int NODE_LIMIT = 6500;
    private static final long RTP_WAIT = 5000;
    private static final double REACH = 4.2;
    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("respawn-anchor-miner.properties");

    private enum Action { WALK, DIG, DROP, CLIMB }
    private enum Phase { SEARCH, NAVIGATE, MINE, COLLECT, WATER, RETRIEVE, RTP_WAIT }
    private record Step(BlockPos from, BlockPos to, Action action) {}
    private record Node(BlockPos p, Step first, double g, double f) {}
    private record Plan(Step step, boolean complete) {}
    private static Phase phase = Phase.SEARCH;
    private static BlockPos target, brokenAt, mining, waterSource, waterDestination;
    private static Step step, waterStep;
    private static Object world, session;
    private static long nextAction, waterDeadline, collectDeadline, mineDeadline, lastProgress;
    private static boolean moved, mineStarted, waterPlaced, waterEntered, waterAttempted;
    private static int beforeCount, oldSlot = -1;
    private static long lastSwap;
    private static Vec3 lastPosition, rtpOrigin;
    private static long ticks, lastPlanTick;
    private static final Set<BlockPos> skipped = new HashSet<>();

    static {
        Properties p=new Properties();
        try(var in=Files.newInputStream(CONFIG)) {
            p.load(in); key=Integer.parseInt(p.getProperty("key","13"));
            if(key<4 || key>290) key=13;
            enabled=Boolean.parseBoolean(p.getProperty("enabled","false"));
        } catch(Exception ignored) {}
    }
    static void bind(int code) {
        if(code!=41 && code>=4 && code<=290) {key=code; save();}
        binding=false;
        previousKey=true;
    }
    static void toggleEnabled(Minecraft mc) {
        enabled=!enabled; if(!enabled) stop(mc); save();
    }
    private static void save() {
        Properties p=new Properties();
        p.setProperty("key",Integer.toString(key));
        p.setProperty("enabled",Boolean.toString(enabled));
        try {Files.createDirectories(CONFIG.getParent()); try(var out=Files.newOutputStream(CONFIG)){p.store(out,"Respawn Anchor Miner");}}
        catch(Exception ex){System.err.println("[Anchor Miner] config: "+ex);}
    }
    private static void keys(Minecraft mc, boolean up, boolean jump) {
        if(up||jump||moved) {
            mc.options.keyUp.setDown(up);
            mc.options.keyJump.setDown(jump);
        }
        moved=up||jump;
    }
    private static void stopMining(Minecraft mc) {
        if(mineStarted && mc.gameMode!=null) mc.gameMode.stopDestroyBlock();
        mining=null; mineStarted=false;
    }
    private static void restoreSlot(Minecraft mc) {
        if(oldSlot>=0 && mc.player!=null) mc.player.getInventory().setSelectedSlot(oldSlot);
        oldSlot=-1;
    }
    static void stop(Minecraft mc) {
        keys(mc,false,false); stopMining(mc); restoreSlot(mc);
        running=false; target=null; step=null; waterStep=null; waterSource=null;
        waterPlaced=false; waterEntered=false; waterAttempted=false;
        phase=Phase.SEARCH; status="OFF";
    }
    private static void fail(Minecraft mc,String reason) {
        stop(mc); status=reason;
        if(mc.player!=null) mc.player.sendSystemMessage(Component.literal("[Anchor Miner] "+reason));
    }
    private static void resetSearch(Minecraft mc) {
        keys(mc,false,false); stopMining(mc); restoreSlot(mc);
        phase=Phase.SEARCH; target=null; step=null; lastPosition=null; nextAction=0;
    }
    private static void skip(Minecraft mc,String reason) {
        if(target!=null) skipped.add(target);
        status=reason; resetSearch(mc);
    }
    private static void start(Minecraft mc) {
        stop(mc); running=true; skipped.clear(); world=mc.level; session=mc.getConnection();
        lastProgress=System.currentTimeMillis(); status="Searching";
    }
    static void tick(Minecraft mc) {
        try {
            if(mc.player==null || mc.level==null || mc.gameMode==null || mc.getConnection()==null) {
                if(running)stop(mc); return;
            }
            boolean down=InputConstants.isKeyDown(key);
            if(enabled && mc.gui.screen()==null && down&&!previousKey) {
                if(running) stop(mc); else start(mc);
            }
            previousKey=down;
            if(!enabled || !running) return;
            if(session!=mc.getConnection()){fail(mc,"Disconnected / server changed");return;}
            if(mc.player.getHealth()<10f || !mc.player.isAlive()){fail(mc,"Emergency stop: health below 5 hearts");return;}
            if(phase!=Phase.WATER&&phase!=Phase.RETRIEVE&&findBucket(mc,true)<0){fail(mc,"Emergency stop: no water bucket");return;}
            if(world!=mc.level) {
                if(phase==Phase.WATER||phase==Phase.RETRIEVE){fail(mc,"World changed during water action");return;}
                world=mc.level; skipped.clear(); resetSearch(mc);
                phase=Phase.RTP_WAIT; nextAction=System.currentTimeMillis()+RTP_WAIT;
                rtpOrigin=mc.player.position();
            }
            if(ChoiceUI.flipRunning()){fail(mc,"Stop Netherite Flip before running Anchor Miner");return;}
            if(mc.gui.screen()!=null || mc.player.containerMenu!=mc.player.inventoryMenu) {
                if(phase==Phase.WATER||phase==Phase.RETRIEVE){fail(mc,"Screen opened during water action");return;}
                keys(mc,false,false); stopMining(mc); return;
            }
            long now=System.currentTimeMillis(); ticks++;
            if(ticks%10==0) mc.gui.hud.setOverlayMessage(Component.literal("[Anchor Miner] "+status),false);
            if(phase==Phase.RTP_WAIT) {
                if(rtpOrigin!=null&&mc.player.position().distanceToSqr(rtpOrigin)>64){rtpOrigin=mc.player.position();nextAction=now+RTP_WAIT;skipped.clear();}
                if(now>=nextAction){phase=Phase.SEARCH;nextAction=0;}
                return;
            }
            if(phase==Phase.WATER || phase==Phase.RETRIEVE){waterTick(mc,now);return;}
            if(mc.player.isInLava()){fail(mc,"Lava detected");return;}
            if(phase==Phase.COLLECT){collect(mc,now);return;}
            if(phase==Phase.MINE){
                if(!anchor(mc,target)){
                    stopMining(mc); keys(mc,false,false); phase=Phase.COLLECT;
                    collectDeadline=now+8000; step=null; status="Collecting anchor"; return;
                }
                if(now>mineDeadline){skip(mc,"Anchor cannot be mined");return;}
                mine(mc,target,true);
                return;
            }
            if(phase==Phase.SEARCH) {
                target=find(mc);
                if(target==null){
                    keys(mc,false,false); stopMining(mc);
                    // The command is server-defined; no repeated sends before the five-second wait.
                    rtpOrigin=mc.player.position(); mc.getConnection().sendCommand("rtp");
                    phase=Phase.RTP_WAIT; nextAction=now+RTP_WAIT; skipped.clear();status="RTP - waiting 5 seconds"; return;
                }
                phase=Phase.NAVIGATE; step=null; lastPosition=mc.player.position();lastProgress=now;lastPlanTick=0;
            }
            if(!anchor(mc,target)){resetSearch(mc);return;}
            status="Anchor "+target.getX()+", "+target.getY()+", "+target.getZ()+" | "+Math.round(mc.player.position().distanceTo(Vec3.atCenterOf(target)))+"m";
            BlockHitResult visible=hit(mc,mc.player.getEyePosition(),Vec3.atCenterOf(target),false);
            if(isHit(visible,target)&&mc.player.getEyePosition().distanceTo(visible.getLocation())<=REACH){
                keys(mc,false,false); stopMining(mc); brokenAt=target; beforeCount=countAnchors(mc); mineDeadline=now+40000;phase=Phase.MINE;return;
            }
            if(lastPosition==null||mc.player.position().distanceToSqr(lastPosition)>0.20){
                lastPosition=mc.player.position();lastProgress=now;
            }
            if(now-lastProgress>22000){skip(mc,"No progress; target skipped");return;}
            if(step!=null && reached(mc,step.to)){step=null;lastPlanTick=0;stopMining(mc);}
            if(step==null && (lastPlanTick==0||ticks-lastPlanTick>=5)){
                lastPlanTick=ticks;
                step=choosePlan(mc,mc.player.blockPosition(),target);
                if(step==null){skip(mc,"No safe route");return;}
            }
            if(step==null){keys(mc,false,false);return;}
            execute(mc,step,now);
        } catch(RuntimeException e) {
            System.err.println("[Anchor Miner] "+e);
            fail(mc,"Stopped: "+e.getClass().getSimpleName());
        }
    }

    private static boolean loaded(Minecraft mc,BlockPos p){return p!=null&&mc.level.isLoaded(p);}
    private static BlockState state(Minecraft mc,BlockPos p){return mc.level.getBlockState(p);}
    private static boolean anchor(Minecraft mc,BlockPos p){return loaded(mc,p)&&state(mc,p).is(Blocks.RESPAWN_ANCHOR);}
    private static boolean hazard(Minecraft mc,BlockPos p){
        if(!loaded(mc,p))return true;
        BlockState b=state(mc,p);
        return b.getFluidState().is(FluidTags.LAVA)||b.is(Blocks.POINTED_DRIPSTONE)||b.is(Blocks.MAGMA_BLOCK)||b.is(Blocks.CACTUS)||b.is(Blocks.FIRE)||b.is(Blocks.SOUL_FIRE)||b.is(Blocks.CAMPFIRE)||b.is(Blocks.SOUL_CAMPFIRE)||b.is(Blocks.POWDER_SNOW);
    }
    private static boolean air(Minecraft mc,BlockPos p){return loaded(mc,p)&&state(mc,p).isAir();}
    private static boolean water(Minecraft mc,BlockPos p){return loaded(mc,p)&&state(mc,p).getFluidState().is(FluidTags.WATER);}
    private static boolean sourceWater(Minecraft mc,BlockPos p){return water(mc,p)&&state(mc,p).getFluidState().isSource();}
    private static boolean floor(Minecraft mc,BlockPos p){
        return loaded(mc,p)&&!hazard(mc,p)&&state(mc,p).getFluidState().isEmpty()&&state(mc,p).isFaceSturdy(mc.level,p,Direction.UP);
    }
    private static boolean safe(Minecraft mc,BlockPos p){
        if(!air(mc,p)||!air(mc,p.above())||!floor(mc,p.below()))return false;
        for(Direction d:HORIZONTAL)if(hazard(mc,p.relative(d))||hazard(mc,p.below().relative(d))||hazard(mc,p.above().relative(d)))return false;
        return true;
    }
    private static boolean adjacentHazard(Minecraft mc,BlockPos p){
        for(Direction d:Direction.values()) if(hazard(mc,p.relative(d)))return true;
        return false;
    }
    private static boolean diggable(Minecraft mc,BlockPos p){
        if(!loaded(mc,p)||hazard(mc,p)||adjacentHazard(mc,p))return false;
        BlockState b=state(mc,p);
        return !b.isAir()&&!b.is(Blocks.BEDROCK)&&!b.is(Blocks.RESPAWN_ANCHOR)&&b.getFluidState().isEmpty()&&!b.hasBlockEntity()&&b.getDestroySpeed(mc.level,p)>=0;
    }
    private static BlockPos find(Minecraft mc){
        BlockPos origin=mc.player.blockPosition(),best=null;double dist=Double.MAX_VALUE;
        int r=Math.max(2,mc.options.getEffectiveRenderDistance());
        for(int x=(origin.getX()>>4)-r;x<=(origin.getX()>>4)+r;x++)for(int z=(origin.getZ()>>4)-r;z<=(origin.getZ()>>4)+r;z++){
            if(!mc.level.hasChunk(x,z))continue;
            var sections=mc.level.getChunk(x,z).getSections();
            for(int s=0;s<sections.length;s++){
                var section=sections[s];if(section.hasOnlyAir()||!section.maybeHas(b->b.is(Blocks.RESPAWN_ANCHOR)))continue;
                int y=mc.level.getSectionYFromSectionIndex(s)<<4;
                for(int a=0;a<16;a++)for(int b=0;b<16;b++)for(int c=0;c<16;c++)if(section.getBlockState(a,b,c).is(Blocks.RESPAWN_ANCHOR)){
                    BlockPos p=new BlockPos((x<<4)+a,y+b,(z<<4)+c);
                    double d=Vec3.atCenterOf(p).distanceToSqr(mc.player.position());
                    if(d<dist&&!skipped.contains(p)){dist=d;best=p;}
                }
            }
        }
        return best;
    }
    private static double distance(BlockPos a,BlockPos b){return Vec3.atCenterOf(a).distanceTo(Vec3.atCenterOf(b));}
    private static Vec3 feet(BlockPos p){return new Vec3(p.getX()+.5,p.getY(),p.getZ()+.5);}
    private static boolean reached(Minecraft mc,BlockPos p){
        Vec3 v=mc.player.position().subtract(feet(p));
        return Math.hypot(v.x,v.z)<.43&&Math.abs(v.y)<.65;
    }
    private static boolean goalReached(Minecraft mc,BlockPos p,BlockPos goal,boolean exact){
        if(exact)return p.equals(goal);
        if(distance(p,goal)>3.4)return false;
        return isHit(hit(mc,feet(p).add(0,1.62,0),Vec3.atCenterOf(goal),false),goal);
    }
    private static Plan plan(Minecraft mc,BlockPos start,BlockPos goal,boolean dig,boolean wet,boolean exact,int radius){
        PriorityQueue<Node> open=new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Map<BlockPos,Double> seen=new HashMap<>();
        double initial=distance(start,goal),closest=initial; Node best=null;
        open.add(new Node(start,null,0,initial));seen.put(start,0.0);
        for(int i=0;i<NODE_LIMIT&&!open.isEmpty();i++){
            Node n=open.poll();
            if(n.g>seen.getOrDefault(n.p,Double.MAX_VALUE))continue;
            double d=distance(n.p,goal);
            if(n.first!=null&&goalReached(mc,n.p,goal,exact))return new Plan(n.first,true);
            if(n.first!=null&&d<closest-.2){closest=d;best=n;}
            for(Step s:neighbors(mc,n.p,dig,wet)){
                if(Math.abs(s.to.getX()-start.getX())>radius||Math.abs(s.to.getZ()-start.getZ())>radius||Math.abs(s.to.getY()-start.getY())>24)continue;
                double cost=n.g+switch(s.action){case WALK->1.0+Math.abs(s.to.getY()-s.from.getY())*.35;case DIG->12;case DROP->30+Math.abs(s.to.getY()-s.from.getY());case CLIMB->24;};
                if(cost>=seen.getOrDefault(s.to,Double.MAX_VALUE))continue;
                seen.put(s.to,cost);open.add(new Node(s.to,n.first==null?s:n.first,cost,cost+distance(s.to,goal)));
            }
        }
        return best==null?new Plan(null,false):new Plan(best.first,false);
    }
    private static List<Step> neighbors(Minecraft mc,BlockPos p,boolean dig,boolean wet){
        List<Step> out=new ArrayList<>(16);
        for(Direction dir:HORIZONTAL){
            BlockPos flat=p.relative(dir);
            for(int dy:new int[]{0,1,-1}){
                BlockPos q=flat.offset(0,dy,0);
                if(dy==1&&!air(mc,p.above().above()))continue;
                if(dy==-1&&(!air(mc,flat)||!air(mc,flat.above())))continue;
                if(safe(mc,q))out.add(new Step(p,q,Action.WALK));
                else if(dig&&dy==0&&floor(mc,q.below())&&(air(mc,q)||diggable(mc,q))&&(air(mc,q.above())||diggable(mc,q.above())))
                    out.add(new Step(p,q,Action.DIG));
            }
            if(wet){
                for(int drop=2;drop<=MAX_DROP;drop++){
                    BlockPos q=flat.offset(0,-drop,0);
                    if(!air(mc,q)||!air(mc,q.above()))break;
                    if(safe(mc,q)){if(validDrop(mc,p,q))out.add(new Step(p,q,Action.DROP));break;}
                }
                for(int rise=2;rise<=MAX_CLIMB;rise++){
                    BlockPos q=flat.offset(0,rise,0);
                    if(safe(mc,q)&&validClimb(mc,p,q))out.add(new Step(p,q,Action.CLIMB));
                }
            }
        }
        return out;
    }
    private static boolean validDrop(Minecraft mc,BlockPos from,BlockPos to){
        int drop=from.getY()-to.getY();
        if(drop<2||drop>MAX_DROP||!safe(mc,to)||state(mc,to.below()).is(Blocks.BEDROCK))return false;
        // Never intentionally enter a 1x1 shaft: an adjacent clear lane must run through the whole fall.
        for(int y=to.getY();y<=from.getY()+1;y++){
            BlockPos v=new BlockPos(to.getX(),y,to.getZ());
            if(!air(mc,v)||hazard(mc,v))return false;
        }
        for(Direction d:HORIZONTAL){
            boolean wide=true;
            for(int y=to.getY();y<=from.getY()+1;y++)if(!air(mc,new BlockPos(to.getX(),y,to.getZ()).relative(d))){wide=false;break;}
            if(wide)return true;
        }
        return false;
    }
    private static boolean validClimb(Minecraft mc,BlockPos from,BlockPos to){
        if(!safe(mc,to)||!safe(mc,from)||adjacentHazard(mc,to))return false;
        // Water placed at the top must be able to spill down the player's side.
        for(int y=from.getY();y<=to.getY()+1;y++)if(!air(mc,new BlockPos(from.getX(),y,from.getZ())))return false;
        return floor(mc,to.below())&&feet(from).add(0,1.62,0).distanceTo(Vec3.atCenterOf(to.below()))<=REACH;
    }
    private static Step choosePlan(Minecraft mc,BlockPos start,BlockPos goal){
        // First test a dry detour at least ten blocks wide; then consider digging.
        Plan dry=plan(mc,start,goal,false,false,false,24);
        if(dry.complete)return dry.step;
        if(dry.step!=null&&distance(start,goal)>12)return dry.step;
        Plan dig=plan(mc,start,goal,true,false,false,24);
        if(dig.complete)return dig.step;
        if(dry.step!=null)return dry.step;
        if(dig.step!=null&&distance(start,goal)>12)return dig.step;
        if(canUseWater(mc)){
            Plan wet=plan(mc,start,goal,true,true,false,24);
            if(wet.step!=null){
                if(wet.step.action==Action.DROP||wet.step.action==Action.CLIMB){
                    Plan bypass=plan(mc,start,wet.step.to,false,false,true,10);
                    if(bypass.complete&&bypass.step!=null)return bypass.step;
                }
                return wet.step;
            }
        }
        return dig.step;
    }
    private static float wrap(float x){x%=360;if(x>=180)x-=360;if(x< -180)x+=360;return x;}
    private static float clamp(float x,float min,float max){return Math.max(min,Math.min(max,x));}
    private static boolean look(Minecraft mc,Vec3 point,boolean horizontal){
        Vec3 d=point.subtract(mc.player.getEyePosition());
        float yaw=(float)(Math.toDegrees(Math.atan2(d.z,d.x))-90);
        float pitch=horizontal?0:(float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z)));
        float delta=wrap(yaw-mc.player.getYRot());
        mc.player.setYRot(mc.player.getYRot()+clamp(delta,-12,12));
        mc.player.setXRot(clamp(mc.player.getXRot()+clamp(pitch-mc.player.getXRot(),-12,12),-90,90));
        return Math.abs(wrap(yaw-mc.player.getYRot()))<8&&(horizontal||Math.abs(pitch-mc.player.getXRot())<5);
    }
    private static void walk(Minecraft mc,BlockPos dest,boolean jump){
        boolean aligned=look(mc,feet(dest).add(0,1.62,0),true);
        keys(mc,aligned,jump&&aligned);
    }
    private static BlockHitResult hit(Minecraft mc,Vec3 from,Vec3 to,boolean fluid){
        return mc.level.clip(new ClipContext(from,to,ClipContext.Block.OUTLINE,fluid?ClipContext.Fluid.SOURCE_ONLY:ClipContext.Fluid.NONE,mc.player));
    }
    private static boolean isHit(BlockHitResult hit,BlockPos pos){return hit.getType()==HitResult.Type.BLOCK&&hit.getBlockPos().equals(pos);}
    private static BlockHitResult currentRay(Minecraft mc,boolean fluid){
        Vec3 eye=mc.player.getEyePosition();return hit(mc,eye,eye.add(mc.player.getLookAngle().scale(REACH)),fluid);
    }
    private static void execute(Minecraft mc,Step s,long now){
        if(s.action==Action.DROP||s.action==Action.CLIMB){
            if(!canUseWater(mc)){skip(mc,"Water bucket unavailable");return;}
            if(s.action==Action.DROP&&!validDrop(mc,s.from,s.to)||s.action==Action.CLIMB&&!validClimb(mc,s.from,s.to)){step=null;return;}
            stopMining(mc);keys(mc,false,false);waterStep=s;waterDestination=s.to;
            waterSource=s.action==Action.CLIMB?new BlockPos(s.from.getX(),s.to.getY()-1,s.from.getZ()):s.to;waterPlaced=false;waterEntered=false;waterAttempted=false;
            waterDeadline=now+15000; nextAction=0;phase=Phase.WATER; return;
        }
        if(s.action==Action.DIG){
            BlockPos obstruction=!air(mc,s.to)?s.to:!air(mc,s.to.above())?s.to.above():null;
            if(obstruction!=null){
                keys(mc,false,false);
                if(!diggable(mc,obstruction)){step=null;return;}
                if(!mine(mc,obstruction,false)&&running&&now-lastProgress>8000)skip(mc,"Obstruction not reachable");
                return;
            }
            stopMining(mc);
        }
        if(!safe(mc,s.to)){keys(mc,false,false);step=null;return;}
        if(!mc.player.blockPosition().equals(s.from)&&!mc.player.blockPosition().equals(s.to)&&distance(mc.player.blockPosition(),s.from)>2){keys(mc,false,false);step=null;return;}
        walk(mc,s.to,s.to.getY()>s.from.getY());
    }
    private static boolean selectSlot(Minecraft mc,int slot){
        if(slot<0)return false;
        var inv=mc.player.getInventory();
        if(oldSlot<0)oldSlot=inv.getSelectedSlot();
        if(slot<9){inv.setSelectedSlot(slot);return true;}
        // Swap the inventory stack into the selected hotbar position via a regular container action.
        if(mc.player.containerMenu!=mc.player.inventoryMenu||!mc.player.inventoryMenu.getCarried().isEmpty())return false;
        if(System.currentTimeMillis()-lastSwap<350)return false;
        lastSwap=System.currentTimeMillis();
        mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId,slot,inv.getSelectedSlot(),ContainerInput.SWAP,(Player)mc.player);
        return false; // allow one tick for inventory synchronization
    }
    private static int bestTool(Minecraft mc,BlockState block,boolean requireCorrect){
        var inv=mc.player.getInventory(); int best=-1;float speed=-1;
        for(int i=0;i<36;i++){
            ItemStack st=inv.getItem(i);
            if(st.isEmpty()||st.isDamageableItem()&&st.getMaxDamage()-st.getDamageValue()<=2)continue;
            if(requireCorrect&&!st.isCorrectToolForDrops(block))continue;
            float v=st.getDestroySpeed(block);if(v>speed){speed=v;best=i;}
        }
        return best;
    }
    private static boolean mine(Minecraft mc,BlockPos p,boolean anchor){
        if(!loaded(mc,p)||(!anchor&&!diggable(mc,p)))return false;
        BlockState b=state(mc,p);
        int tool=bestTool(mc,b,anchor);
        if(anchor&&tool<0){fail(mc,"No suitable pickaxe");return false;}
        if(tool>=0&&!selectSlot(mc,tool))return false;
        Vec3 center=Vec3.atCenterOf(p);
        if(!look(mc,center,false))return false;
        BlockHitResult h=currentRay(mc,false);
        if(!isHit(h,p)){stopMining(mc);return false;}
        if(!p.equals(mining)){stopMining(mc);mining=p;}
        if(!mineStarted){mineStarted=mc.gameMode.startDestroyBlock(p,h.getDirection());}
        else mc.gameMode.continueDestroyBlock(p,h.getDirection());
        mc.player.swing(InteractionHand.MAIN_HAND);
        return true;
    }
    private static int countAnchors(Minecraft mc){
        int n=0;for(int i=0;i<36;i++){ItemStack st=mc.player.getInventory().getItem(i);if(st.is(Items.RESPAWN_ANCHOR))n+=st.getCount();}return n;
    }
    private static void collect(Minecraft mc,long now){
        if(countAnchors(mc)>beforeCount){status="Anchor collected";resetSearch(mc);return;}
        if(now>collectDeadline){skip(mc,"Pickup unconfirmed (inventory full or drop unavailable)");return;}
        BlockPos dest=brokenAt;
        double best=Double.MAX_VALUE;
        for(var e:mc.level.entitiesForRendering())if(e instanceof ItemEntity item&&item.getItem().is(Items.RESPAWN_ANCHOR)&&item.position().distanceToSqr(Vec3.atCenterOf(brokenAt))<64){
            double d=item.position().distanceToSqr(mc.player.position());if(d<best){best=d;dest=item.blockPosition();}
        }
        if(dest==null)return;
        if(reached(mc,dest)){keys(mc,false,false);return;}
        if(safe(mc,dest)){
            Plan p=plan(mc,mc.player.blockPosition(),dest,false,false,true,10);
            if(p.step!=null)execute(mc,p.step,now);else keys(mc,false,false);
        }else keys(mc,false,false);
    }
    private static boolean canUseWater(Minecraft mc){
        // Water evaporates in the Nether. Refuse all water-dependent transitions there.
        return !mc.level.dimensionType().ultraWarm() && findBucket(mc,true)>=0;
    }
    private static int findBucket(Minecraft mc,boolean full){
        var inv=mc.player.getInventory();
        for(int i=0;i<36;i++)if(inv.getItem(i).is(full?Items.WATER_BUCKET:Items.BUCKET))return i;
        return mc.player.getOffhandItem().is(full?Items.WATER_BUCKET:Items.BUCKET)?40:-1;
    }
    private static InteractionHand bucketHand(Minecraft mc,boolean full){
        int slot=findBucket(mc,full);
        if(slot==40)return InteractionHand.OFF_HAND;
        if(slot<0||!selectSlot(mc,slot))return null;
        return InteractionHand.MAIN_HAND;
    }
    private static boolean useBucket(Minecraft mc,BlockPos aim,boolean full,Direction face){
        InteractionHand hand=bucketHand(mc,full);if(hand==null)return false;
        Vec3 point=Vec3.atCenterOf(aim);
        if(full&&face!=null)point=point.add(face.getStepX()*.499,face.getStepY()*.499,face.getStepZ()*.499);
        if(!look(mc,point,false))return false;
        BlockHitResult h=currentRay(mc,!full);
        if(!isHit(h,aim)||(full&&face!=null&&h.getDirection()!=face))return false;
        mc.gameMode.useItem(mc.player,hand);mc.player.swing(hand);return true;
    }
    private static Direction sideToward(BlockPos block,BlockPos adjacent){
        for(Direction d:HORIZONTAL)if(block.getX()+d.getStepX()==adjacent.getX()&&block.getZ()+d.getStepZ()==adjacent.getZ())return d;
        return Direction.UP;
    }
    private static void waterTick(Minecraft mc,long now){
        if(waterStep==null||waterSource==null){fail(mc,"Missing water state");return;}
        if(now>waterDeadline){fail(mc,"Water action timed out; stop and recover bucket manually");return;}
        if(phase==Phase.RETRIEVE){
            status="Recovering water";keys(mc,false,false);
            if(findBucket(mc,true)>=0&&!sourceWater(mc,waterSource)){waterDone(mc);return;}
            if(now>=nextAction){
                if(sourceWater(mc,waterSource)&&useBucket(mc,waterSource,false,null)){nextAction=now+350;}
            }
            return;
        }
        if(sourceWater(mc,waterSource))waterPlaced=true;
        if(!waterPlaced&&waterAttempted&&now>=nextAction+500&&findBucket(mc,true)<0){
            fail(mc,"Water placement not confirmed");return;
        }
        if(waterStep.action==Action.DROP){
            status="Water clutch / descent";
            // Select the bucket and aim down before leaving the ledge.
            Vec3 landing=Vec3.atCenterOf(waterSource.below()).add(0,.499,0);
            Vec3 delta=mc.player.position().subtract(feet(waterDestination));
            if(!waterPlaced){
                if(bucketHand(mc,true)==null){keys(mc,false,false);return;}
                boolean aligned=look(mc,landing,false);
                if(!waterEntered&&mc.player.onGround()&&!validDrop(mc,waterStep.from,waterStep.to)){fail(mc,"Drop no longer safe");return;}
                if(aligned&&now>=nextAction&&mc.player.getEyePosition().distanceTo(landing)<REACH
                        &&useBucket(mc,waterSource.below(),true,Direction.UP)){
                    waterAttempted=true;nextAction=now+250;keys(mc,false,false);return;
                }
                // During the fall, continue correcting the horizontal position without resetting pitch.
                keys(mc,aligned&&Math.hypot(delta.x,delta.z)>.22,false);
            }else if(Math.hypot(delta.x,delta.z)>.25)walk(mc,waterDestination,false);
            else keys(mc,false,false);
            if(!mc.player.onGround()||Math.hypot(delta.x,delta.z)<.35)waterEntered=true;
            if(waterPlaced&&(mc.player.isInWater()||mc.player.onGround())&&Math.abs(delta.y)<1.5){
                phase=Phase.RETRIEVE;waterDeadline=now+8000;nextAction=0;
            }
        }else{
            status="Water climb";
            if(!waterPlaced){
                keys(mc,false,false);
                if(now>=nextAction&&useBucket(mc,waterDestination.below(),true,sideToward(waterDestination.below(),waterSource))){waterAttempted=true;nextAction=now+350;}
                return;
            }
            if(mc.player.position().y>=waterDestination.getY()-.35){
                walk(mc,waterDestination,true);
                if(reached(mc,waterDestination)||mc.player.onGround()&&mc.player.blockPosition().equals(waterDestination)){
                    phase=Phase.RETRIEVE;waterDeadline=now+8000;nextAction=0;
                }
            }else{
                // Remain in the falling water column, then cross onto the ledge.
                BlockPos column=new BlockPos(waterStep.from.getX(),mc.player.blockPosition().getY(),waterStep.from.getZ());
                Vec3 delta=mc.player.position().subtract(feet(column));
                if(Math.hypot(delta.x,delta.z)>.25)walk(mc,column,true);
                else keys(mc,false,true);
            }
        }
    }
    private static void waterDone(Minecraft mc){
        keys(mc,false,false);restoreSlot(mc);waterStep=null;waterSource=null;waterDestination=null;
        step=null;waterAttempted=false;waterPlaced=false;waterEntered=false;phase=Phase.NAVIGATE;
        lastProgress=System.currentTimeMillis();lastPlanTick=0;
    }
}
