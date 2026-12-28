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
    private static final int NODE_LIMIT = 7500;
    private static final int PLAN_RADIUS = 30;
    private static final long RTP_WAIT = 5000;
    private static final double REACH = 4.2;
    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("respawn-anchor-miner.properties");

    private enum Action { WALK, DIG, DROP, CLIMB }
    private enum Phase { SEARCH, NAVIGATE, MINE, COLLECT, WATER, RETRIEVE, RTP_WAIT }
    private record Step(BlockPos from, BlockPos to, Action action) {}
    private record Node(BlockPos p, Node parent, Step via, double g, double f) {}
    private record Plan(List<Step> path, boolean complete, double cost, double remaining) {
        Step first(){return path.isEmpty()?null:path.get(0);}
        boolean available(){return !path.isEmpty();}
    }
    private static Phase phase = Phase.SEARCH;
    private static BlockPos target, brokenAt, mining, waterSource, waterDestination;
    private static Step step, waterStep;
    private static final Deque<Step> route = new ArrayDeque<>();
    private static final Set<Step> blocked = new HashSet<>();
    private static long stepDeadline, stepProgressTime, waterCooldownUntil;
    private static boolean climbCrossing;
    private static int fullBucketsBefore;
    private static double closestStepDistance;
    private static boolean sprinting;
    private static float yawVelocity, pitchVelocity;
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
    private static void keys(Minecraft mc, boolean up, boolean jump) {keys(mc,up,jump,false);}
    private static void keys(Minecraft mc, boolean up, boolean jump, boolean sprint) {
        sprint=sprint&&up;
        if(up||jump||moved||sprinting){
            mc.options.keyUp.setDown(up);
            mc.options.keyJump.setDown(jump);
            mc.options.keySprint.setDown(sprint);
        }
        if(sprinting&&!sprint&&mc.player!=null)mc.player.setSprinting(false);
        if(sprint&&mc.player!=null)mc.player.setSprinting(true);
        sprinting=sprint;
        moved=up||jump;
    }
    private static void clearRoute(){
        route.clear();step=null;lastPlanTick=0;stepDeadline=0;
        closestStepDistance=Double.MAX_VALUE;stepProgressTime=0;
    }
    private static void acceptPlan(Plan p){
        clearRoute();
        if(p!=null)route.addAll(p.path());
    }
    private static void advanceStep(Minecraft mc,long now){
        stopMining(mc);
        step=route.pollFirst();
        if(step==null)return;
        // Merge safe straight ground runs. Jump, dig and water actions are never merged.
        if(step.action==Action.WALK&&step.to.getY()==step.from.getY()){
            int dx=Integer.signum(step.to.getX()-step.from.getX()),dz=Integer.signum(step.to.getZ()-step.from.getZ());
            BlockPos start=step.from,end=step.to;
            for(int i=1;i<6&&!route.isEmpty();i++){
                Step n=route.peekFirst();
                if(n.action!=Action.WALK||!n.from.equals(end)||n.to.getY()!=end.getY()||
                   Integer.signum(n.to.getX()-end.getX())!=dx||Integer.signum(n.to.getZ()-end.getZ())!=dz||!walkEdgeSafe(mc,n.from,n.to))break;
                end=route.removeFirst().to;
            }
            step=new Step(start,end,Action.WALK);
        }
        stepDeadline=now+(step.action==Action.DIG?24000:8000);
        stepProgressTime=now;closestStepDistance=mc.player.position().distanceTo(feet(step.to));
    }
    private static void replan(Minecraft mc,boolean rememberFailure){
        if(rememberFailure&&step!=null){
            Step b=step;
            if(step.action==Action.WALK&&step.from.getY()==step.to.getY()&&distance(step.from,step.to)>1.5){
                int dx=Integer.signum(step.to.getX()-step.from.getX()),dz=Integer.signum(step.to.getZ()-step.from.getZ());
                BlockPos at=mc.player.blockPosition();
                b=new Step(at,at.offset(dx,0,dz),Action.WALK);
            }
            blocked.add(b);
        }
        keys(mc,false,false);stopMining(mc);clearRoute();
    }
    private static void stopMining(Minecraft mc) {
        if(mineStarted) mc.options.keyAttack.setDown(false);
        mining=null; mineStarted=false;
    }
    private static void restoreSlot(Minecraft mc) {
        if(oldSlot>=0 && mc.player!=null) mc.player.getInventory().setSelectedSlot(oldSlot);
        oldSlot=-1;
    }
    static void stop(Minecraft mc) {
        keys(mc,false,false); stopMining(mc); restoreSlot(mc);
        running=false; target=null; clearRoute(); blocked.clear(); waterStep=null; waterSource=null; yawVelocity=pitchVelocity=0;
        waterPlaced=false; waterEntered=false; waterAttempted=false;climbCrossing=false;waterCooldownUntil=0;
        phase=Phase.SEARCH; status="OFF";
    }
    private static void fail(Minecraft mc,String reason) {
        stop(mc); status=reason;
        if(mc.player!=null) mc.player.sendSystemMessage(Component.literal("[Anchor Miner] "+reason));
    }
    private static void resetSearch(Minecraft mc) {
        keys(mc,false,false); stopMining(mc); restoreSlot(mc);
        phase=Phase.SEARCH; target=null; clearRoute(); blocked.clear(); lastPosition=null; nextAction=0;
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
            if(now<waterCooldownUntil){keys(mc,false,false);return;}
            if(mc.player.isInLava()){fail(mc,"Lava detected");return;}
            if(phase==Phase.COLLECT){collect(mc,now);return;}
            if(phase==Phase.MINE){
                if(anchor(mc,target)&&wetAnchor(mc,target)){skip(mc,"Anchor touching water - skipped");return;}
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
                phase=Phase.NAVIGATE; clearRoute();blocked.clear();lastPosition=mc.player.position();lastProgress=now;
            }
            if(!anchor(mc,target)){resetSearch(mc);return;}
            if(wetAnchor(mc,target)){skip(mc,"Anchor touching water - skipped");return;}
            status="Anchor "+target.getX()+", "+target.getY()+", "+target.getZ()+" | "+Math.round(mc.player.position().distanceTo(Vec3.atCenterOf(target)))+"m";
            BlockHitResult visible=hit(mc,mc.player.getEyePosition(),Vec3.atCenterOf(target),false);
            if(isHit(visible,target)&&mc.player.getEyePosition().distanceTo(visible.getLocation())<=REACH){
                keys(mc,false,false); stopMining(mc); brokenAt=target; beforeCount=countAnchors(mc); mineDeadline=now+40000;phase=Phase.MINE;return;
            }
            if(lastPosition==null||mc.player.position().distanceToSqr(lastPosition)>0.20){
                lastPosition=mc.player.position();lastProgress=now;
            }
            if(now-lastProgress>22000&&!(step!=null&&step.action==Action.DIG&&now<stepDeadline)){skip(mc,"No progress; target skipped");return;}
            if(step!=null&&stepReached(mc,step)){
                step=null;stepDeadline=0;lastProgress=now;
            }
            if(step==null&&!route.isEmpty()) advanceStep(mc,now);
            if(step==null){
                // Do not plan from a transient airborne block coordinate during a jump.
                if(!mc.player.onGround()){keys(mc,false,false);return;}
                if(lastPlanTick!=0&&ticks-lastPlanTick<5){keys(mc,false,false);return;}
                Plan plan=choosePlan(mc,mc.player.blockPosition(),target);
                if(plan==null||!plan.available()){skip(mc,"No safe route");return;}
                acceptPlan(plan);lastPlanTick=ticks;advanceStep(mc,now);
            }
            if(step==null){keys(mc,false,false);return;}
            double stepDistance=mc.player.position().distanceTo(feet(step.to));
            if(stepDistance<closestStepDistance-.12){closestStepDistance=stepDistance;stepProgressTime=now;}
            if(now>stepDeadline||(step.action==Action.WALK&&now-stepProgressTime>3200)){
                replan(mc,true);return;
            }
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
    private static boolean passable(Minecraft mc,BlockPos p){
        return loaded(mc,p)&&!hazard(mc,p)&&state(mc,p).getFluidState().isEmpty()&&state(mc,p).getCollisionShape(mc.level,p).isEmpty();
    }
    private static boolean water(Minecraft mc,BlockPos p){return loaded(mc,p)&&state(mc,p).getFluidState().is(FluidTags.WATER);}
    private static boolean sourceWater(Minecraft mc,BlockPos p){return water(mc,p)&&state(mc,p).getFluidState().isSource();}
    private static boolean wetAnchor(Minecraft mc,BlockPos p){
        if(water(mc,p))return true;
        for(Direction d:Direction.values())if(water(mc,p.relative(d)))return true;
        return false;
    }
    private static boolean floor(Minecraft mc,BlockPos p){
        return loaded(mc,p)&&!hazard(mc,p)&&state(mc,p).getFluidState().isEmpty()&&state(mc,p).isFaceSturdy(mc.level,p,Direction.UP);
    }
    private static boolean safe(Minecraft mc,BlockPos p){
        if(!passable(mc,p)||!passable(mc,p.above())||!floor(mc,p.below()))return false;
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
                    if(d<dist&&!skipped.contains(p)&&!wetAnchor(mc,p)){dist=d;best=p;}
                }
            }
        }
        return best;
    }
    private static double distance(BlockPos a,BlockPos b){return Vec3.atCenterOf(a).distanceTo(Vec3.atCenterOf(b));}
    private static Vec3 feet(BlockPos p){return new Vec3(p.getX()+.5,p.getY(),p.getZ()+.5);}
    private static boolean reached(Minecraft mc,BlockPos p){
        Vec3 v=mc.player.position().subtract(feet(p));
        return Math.hypot(v.x,v.z)<.48&&Math.abs(v.y)<.45;
    }
    private static boolean goalReached(Minecraft mc,BlockPos p,BlockPos goal,boolean exact){
        if(exact)return p.equals(goal);
        if(distance(p,goal)>3.4)return false;
        return isHit(hit(mc,feet(p).add(0,1.62,0),Vec3.atCenterOf(goal),false),goal);
    }
    private static boolean stepReached(Minecraft mc,Step st){
        Vec3 loc=mc.player.position(),a=feet(st.from),b=feet(st.to);
        if(st.to.getY()>st.from.getY()&&(!mc.player.onGround()||loc.y<st.to.getY()-.15))return false;
        if(Math.abs(loc.y-b.y)>.48)return false;
        if(reached(mc,st.to))return true;
        double dx=b.x-a.x,dz=b.z-a.z,l=dx*dx+dz*dz;
        if(l<.01)return false;
        double progress=((loc.x-a.x)*dx+(loc.z-a.z)*dz)/l;
        double cross=Math.abs((loc.x-a.x)*dz-(loc.z-a.z)*dx)/Math.sqrt(l);
        return progress>=.92&&cross<.58&&mc.player.onGround();
    }
    private static List<Step> path(Node n){
        ArrayDeque<Step> out=new ArrayDeque<>();
        for(Node a=n;a!=null&&a.via!=null;a=a.parent)out.addFirst(a.via);
        return List.copyOf(out);
    }
    private static double horizontalDistance(BlockPos a,BlockPos b){
        return Math.hypot(a.getX()-b.getX(),a.getZ()-b.getZ());
    }
    private static double forwardAlignment(Step s,BlockPos goal){
        double dx=s.to.getX()-s.from.getX(),dz=s.to.getZ()-s.from.getZ();
        double gx=goal.getX()-s.from.getX(),gz=goal.getZ()-s.from.getZ();
        double len=Math.hypot(dx,dz)*Math.hypot(gx,gz);
        return len<.01?0:(dx*gx+dz*gz)/len;
    }
    private static double stepAlignment(Step a,Step b){
        if(a==null||b==null)return 1;
        double ax=a.to.getX()-a.from.getX(),az=a.to.getZ()-a.from.getZ();
        double bx=b.to.getX()-b.from.getX(),bz=b.to.getZ()-b.from.getZ();
        double len=Math.hypot(ax,az)*Math.hypot(bx,bz);
        return len<.01?1:(ax*bx+az*bz)/len;
    }
    private static boolean uphillToward(Step s,BlockPos goal){
        if(s.action!=Action.WALK&&s.action!=Action.CLIMB)return false;
        if(s.to.getY()<=s.from.getY())return false;
        if(goal.getY()<s.from.getY()-2&&horizontalDistance(s.from,goal)<5)return false;
        return forwardAlignment(s,goal)>=.64&&horizontalDistance(s.from,goal)-horizontalDistance(s.to,goal)>.30;
    }
    private static Step preferredAscent(Minecraft mc,BlockPos start,BlockPos goal,boolean allowWet){
        Step best=null;double score=Double.NEGATIVE_INFINITY;
        for(Step s:neighbors(mc,start,false,allowWet)){
            if(blocked.contains(s)||!uphillToward(s,goal))continue;
            double v=4*forwardAlignment(s,goal)+(s.action==Action.WALK?2:0)-.12*Math.abs(s.to.getY()-s.from.getY());
            if(v>score){best=s;score=v;}
        }
        return best;
    }
    private static double travelCost(Step s,Step previous,BlockPos goal,boolean directRise){
        double alignment=forwardAlignment(s,goal);
        double cost=switch(s.action){
            case WALK->Math.max(1.0,horizontalDistance(s.from,s.to))
                +(s.to.getY()<s.from.getY()?.18:0)
                +.40*(1-alignment);
            case DIG->10;
            case DROP->30+Math.abs(s.to.getY()-s.from.getY());
            case CLIMB->6+Math.abs(s.to.getY()-s.from.getY())*.6;
        };
        // Reward a straight, climbable stair-like slope over a lateral sidetrack.
        if(directRise&&s.action==Action.WALK&&!uphillToward(s,goal))cost+=1.75;
        if(previous!=null&&previous.action==Action.WALK&&s.action==Action.WALK)
            cost+=.30*(1-stepAlignment(previous,s));
        return cost;
    }
    private static Plan plan(Minecraft mc,BlockPos start,BlockPos goal,boolean dig,boolean wet,boolean exact,int radius){
        return plan(mc,start,goal,dig,wet,exact,radius,null);
    }
    private static Plan plan(Minecraft mc,BlockPos start,BlockPos goal,boolean dig,boolean wet,boolean exact,int radius,Step forcedFirst){
        PriorityQueue<Node> open=new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Map<BlockPos,Double> seen=new HashMap<>();
        double initial=distance(start,goal),closest=initial; Node best=null;
        open.add(new Node(start,null,null,0,initial));seen.put(start,0.0);
        for(int i=0;i<NODE_LIMIT&&!open.isEmpty();i++){
            Node n=open.poll();
            if(n.g>seen.getOrDefault(n.p,Double.MAX_VALUE))continue;
            double d=distance(n.p,goal);
            if(n.via!=null&&goalReached(mc,n.p,goal,exact))return new Plan(path(n),true,n.g,d);
            if(n.via!=null&&(d<closest-.12||Math.abs(d-closest)<.12&&best!=null&&n.g<best.g)){
                closest=d;best=n;
            }
            List<Step> options=neighbors(mc,n.p,dig,wet);
            boolean directRise=options.stream().anyMatch(s->s.action==Action.WALK&&!blocked.contains(s)&&uphillToward(s,goal));
            for(Step s:options){
                if(blocked.contains(s)||n.parent==null&&forcedFirst!=null&&!forcedFirst.equals(s))continue;
                if(Math.abs(s.to.getX()-start.getX())>radius||Math.abs(s.to.getZ()-start.getZ())>radius||Math.abs(s.to.getY()-start.getY())>27)continue;
                double cost=n.g+travelCost(s,n.via,goal,directRise);
                if(cost>=seen.getOrDefault(s.to,Double.MAX_VALUE))continue;
                seen.put(s.to,cost);open.add(new Node(s.to,n,s,cost,cost+distance(s.to,goal)));
            }
        }
        return best==null?new Plan(List.of(),false,0,initial):new Plan(path(best),false,best.g,closest);
    }
    private static boolean walkEdgeSafe(Minecraft mc,BlockPos from,BlockPos to){
        int dx=to.getX()-from.getX(),dy=to.getY()-from.getY(),dz=to.getZ()-from.getZ();
        if(Math.abs(dx)>1||Math.abs(dz)>1||Math.abs(dy)>1||dx==0&&dz==0||!safe(mc,to))return false;
        if(dx!=0&&dz!=0){
            if(dy!=0)return false; // no diagonal jumping around solid corners
            return safe(mc,from.offset(dx,0,0))&&safe(mc,from.offset(0,0,dz));
        }
        if(dy==1)return passable(mc,from.above().above())&&passable(mc,to.above());
        if(dy==-1)return passable(mc,to.above().above())&&passable(mc,to.above());
        return true;
    }
    private static List<Step> neighbors(Minecraft mc,BlockPos p,boolean dig,boolean wet){
        List<Step> out=new ArrayList<>(24);
        for(Direction dir:HORIZONTAL){
            BlockPos flat=p.relative(dir);
            for(int dy:new int[]{0,1,-1}){
                BlockPos q=flat.offset(0,dy,0);
                if(walkEdgeSafe(mc,p,q))out.add(new Step(p,q,Action.WALK));
                else if(dig&&dy==0&&floor(mc,q.below())&&(passable(mc,q)||diggable(mc,q))&&(passable(mc,q.above())||diggable(mc,q.above())))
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
        for(int dx:new int[]{-1,1})for(int dz:new int[]{-1,1}){
            BlockPos q=p.offset(dx,0,dz);
            if(walkEdgeSafe(mc,p,q))out.add(new Step(p,q,Action.WALK));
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
        Direction face=sideToward(to.below(),from);
        return floor(mc,to.below())&&state(mc,to.below()).isFaceSturdy(mc.level,to.below(),face)
                &&feet(from).add(0,1.62,0).distanceTo(Vec3.atCenterOf(to.below()))<=REACH;
    }
    private static Plan choosePlan(Minecraft mc,BlockPos start,BlockPos goal){
        Plan dry=plan(mc,start,goal,false,false,false,PLAN_RADIUS);
        boolean water=canUseWater(mc);
        Step direct=preferredAscent(mc,start,goal,water);
        if(direct!=null&&!direct.equals(dry.first())){
            Plan ascent=plan(mc,start,goal,false,direct.action==Action.CLIMB,false,PLAN_RADIUS,direct);
            if(ascent.available()&&((ascent.complete&&(!dry.complete||ascent.cost<=dry.cost+9))
               ||(!dry.complete&&ascent.remaining<=dry.remaining+.7&&ascent.cost<=dry.cost+10)))return ascent;
        }
        // A short dry route normally beats mining or placing water.
        if(dry.complete&&dry.cost<=distance(start,goal)+8)return dry;
        Plan dig=plan(mc,start,goal,true,false,false,PLAN_RADIUS);
        Plan wet=water?plan(mc,start,goal,true,true,false,PLAN_RADIUS):null;
        List<Plan> candidates=new ArrayList<>();
        if(dry.available())candidates.add(dry);
        if(dig.available())candidates.add(dig);
        if(wet!=null&&wet.available())candidates.add(wet);
        if(candidates.isEmpty())return null;
        // Prefer a complete route; compare meaningful remaining distance for partial routes.
        candidates.sort(Comparator.comparingDouble(p->(p.complete?0:10000+p.remaining*7)+p.cost));
        Plan best=candidates.get(0);
        Step first=best.first();
        if(first!=null&&first.action==Action.DROP){
            Plan bypass=plan(mc,start,first.to,false,false,true,10);
            if(bypass.complete&&bypass.available())return bypass;
        }
        return best;
    }
    private static float wrap(float x){x%=360;if(x>=180)x-=360;if(x< -180)x+=360;return x;}
    private static float clamp(float x,float min,float max){return Math.max(min,Math.min(max,x));}
    private static float approachAngle(float delta,float velocity,float maxSpeed){
        float desired=clamp(delta*.52f,-maxSpeed,maxSpeed);
        float next=velocity+clamp(desired-velocity,-5.5f,5.5f);
        if(Math.signum(next)!=Math.signum(delta))next=0;
        if(Math.abs(next)>Math.abs(delta))next=delta;
        return next;
    }
    private static boolean look(Minecraft mc,Vec3 point,boolean horizontal){
        Vec3 d=point.subtract(mc.player.getEyePosition());
        float yaw=Math.hypot(d.x,d.z)<.08?mc.player.getYRot():(float)(Math.toDegrees(Math.atan2(d.z,d.x))-90);
        float pitch=horizontal?clamp((float)-Math.toDegrees(Math.atan2(d.y,Math.max(1.0,Math.hypot(d.x,d.z)))),-13,15):(float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z)));
        // Gentle camera variation on long open walks only. Never perturb block,
        // bucket or jump aim; this is ordinary camera presentation, not evasion.
        if(horizontal&&phase==Phase.NAVIGATE&&step!=null&&step.action==Action.WALK&&
            step.from.getY()==step.to.getY()&&distance(step.from,step.to)>=3&&Math.hypot(d.x,d.z)>2){
            yaw+=(float)(.65*Math.sin(ticks*.11)+.35*Math.sin(ticks*.047));
            pitch+=(float)(1.35*Math.sin(ticks*.079)+.45*Math.sin(ticks*.17));
        }
        float delta=wrap(yaw-mc.player.getYRot()),dp=pitch-mc.player.getXRot();
        if(Math.abs(delta)<.3f)yawVelocity=delta;else yawVelocity=approachAngle(delta,yawVelocity, horizontal?14:22);
        if(Math.abs(dp)<.3f)pitchVelocity=dp;else pitchVelocity=approachAngle(dp,pitchVelocity,horizontal?8:22);
        mc.player.setYRot(mc.player.getYRot()+yawVelocity);
        mc.player.setXRot(clamp(mc.player.getXRot()+pitchVelocity,-90,90));
        return Math.abs(wrap(yaw-mc.player.getYRot()))<(horizontal?13:5)&&(horizontal||Math.abs(pitch-mc.player.getXRot())<3);
    }
    private static void walk(Minecraft mc,BlockPos dest,boolean jump,boolean sprint){
        Vec3 p=feet(dest).add(0,1.35,0);
        boolean aligned=look(mc,p,true);
        keys(mc,aligned,jump&&aligned,sprint&&aligned);
    }
    private static void walk(Minecraft mc,BlockPos dest,boolean jump){walk(mc,dest,jump,false);}
    private static boolean segmentSafe(Minecraft mc,Step s){
        int dy=s.to.getY()-s.from.getY();
        if(dy!=0)return walkEdgeSafe(mc,s.from,s.to);
        int dx=Integer.signum(s.to.getX()-s.from.getX()),dz=Integer.signum(s.to.getZ()-s.from.getZ());
        if(dx==0&&dz==0)return false;
        BlockPos at=s.from;
        for(int i=0;i<7&&!at.equals(s.to);i++){
            BlockPos n=at.offset(dx,0,dz);
            if(!walkEdgeSafe(mc,at,n))return false;
            at=n;
        }
        return at.equals(s.to);
    }
    private static boolean nearSegment(Minecraft mc,Step s){
        Vec3 pos=mc.player.position(),a=feet(s.from),b=feet(s.to);
        double dx=b.x-a.x,dz=b.z-a.z,len=dx*dx+dz*dz;
        if(len<.01)return false;
        double t=Math.max(0,Math.min(1,((pos.x-a.x)*dx+(pos.z-a.z)*dz)/len));
        return Math.hypot(pos.x-a.x-t*dx,pos.z-a.z-t*dz)<1.1;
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
            if(!canUseWater(mc)){replan(mc,true);return;}
            if(!mc.player.onGround()){keys(mc,false,false);return;}
            if(s.action==Action.DROP){
                Plan bypass=plan(mc,mc.player.blockPosition(),s.to,false,false,true,10);
                if(bypass.complete&&bypass.available()){
                    // Preserve the tail; the detour ends at this same destination.
                    ArrayDeque<Step> tail=new ArrayDeque<>(route);
                    acceptPlan(bypass);route.addAll(tail);advanceStep(mc,now);return;
                }
            }
            if(s.action==Action.DROP&&!validDrop(mc,s.from,s.to)||s.action==Action.CLIMB&&!validClimb(mc,s.from,s.to)){replan(mc,true);return;}
            stopMining(mc);keys(mc,false,false);
            waterStep=s;waterDestination=s.to;
            waterSource=s.action==Action.CLIMB?new BlockPos(s.from.getX(),s.to.getY()-1,s.from.getZ()):s.to;
            waterPlaced=false;waterEntered=false;waterAttempted=false;climbCrossing=false;fullBucketsBefore=bucketCount(mc,true);
            waterDeadline=now+18000;nextAction=0;phase=Phase.WATER;
            return;
        }
        if(s.action==Action.DIG){
            BlockPos obstruction=!passable(mc,s.to)?s.to:!passable(mc,s.to.above())?s.to.above():null;
            if(obstruction!=null){
                keys(mc,false,false);
                if(!diggable(mc,obstruction)){replan(mc,true);return;}
                if(!mine(mc,obstruction,false)&&running&&now>stepDeadline)replan(mc,true);
                return;
            }
            stopMining(mc);
        }
        if(!segmentSafe(mc,s)||!nearSegment(mc,s)){replan(mc,true);return;}
        boolean jump=s.to.getY()>s.from.getY();
        Vec3 delta=mc.player.position().subtract(feet(s.to));
        double flat=Math.hypot(delta.x,delta.z);
        if(jump){
            // Face along the step instead of turning back towards its center mid-jump.
            Vec3 from=feet(s.from),to=feet(s.to),pos=mc.player.position();
            double dx=to.x-from.x,dz=to.z-from.z;
            double progress=((pos.x-from.x)*dx+(pos.z-from.z)*dz)/(dx*dx+dz*dz);
            Vec3 aim=to.add(dx*(mc.player.onGround()&&progress<.45?.30:1.0),1.35,dz*(mc.player.onGround()&&progress<.45?.30:1.0));
            boolean aligned=look(mc,aim,true);
            if(progress>=.96&&!mc.player.onGround()){
                keys(mc,false,false); // land on the step before advancing
            }else{
                boolean doJump=flat<1.10&&mc.player.onGround()||!mc.player.onGround();
                keys(mc,aligned,aligned&&doJump,false);
            }
            return;
        }
        boolean sprint=s.action==Action.WALK&&s.to.getY()==s.from.getY()&&flat>1.0
                &&distance(s.from,s.to)>1.5&&mc.player.onGround();
        walk(mc,s.to,false,sprint);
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
        if(!loaded(mc,p)||(!anchor&&!diggable(mc,p))){stopMining(mc);return false;}
        if(!mc.player.onGround()||mc.player.isInWater()){stopMining(mc);return false;}
        BlockState b=state(mc,p);
        int tool=bestTool(mc,b,anchor);
        if(anchor&&tool<0){fail(mc,"No suitable pickaxe");return false;}
        if(tool>=0){
            int selected=mc.player.getInventory().getSelectedSlot();
            if(selected!=tool){
                stopMining(mc);
                selectSlot(mc,tool);
                return false; // wait for game input / held-item state on next tick
            }
        }
        Vec3 center=Vec3.atCenterOf(p);
        if(!look(mc,center,false)){stopMining(mc);return false;}
        BlockHitResult h=currentRay(mc,false);
        // Use the game's actual crosshair result, not an internally constructed dig target.
        // Holding Attack lets the normal game loop manage timing, animation, and block breaking.
        if(!isHit(h,p)||!(mc.hitResult instanceof BlockHitResult actual)||!isHit(actual,p)
                ||mc.player.getEyePosition().distanceTo(actual.getLocation())>REACH){
            stopMining(mc);return false;
        }
        if(!p.equals(mining)){stopMining(mc);mining=p;}
        mc.options.keyAttack.setDown(true);
        mineStarted=true;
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
        if(dest==null){keys(mc,false,false);return;}
        if(reached(mc,dest)){keys(mc,false,false);return;}
        if(safe(mc,dest)){
            Plan p=plan(mc,mc.player.blockPosition(),dest,false,false,true,10);
            if(p.first()!=null)execute(mc,p.first(),now);else keys(mc,false,false);
        }else keys(mc,false,false);
    }
    private static boolean canUseWater(Minecraft mc){
        // Water evaporates in the Nether. Refuse all water-dependent transitions there.
        return !mc.level.dimension().identifier().getPath().equals("the_nether") && findBucket(mc,true)>=0;
    }
    private static int findBucket(Minecraft mc,boolean full){
        var inv=mc.player.getInventory();
        for(int i=0;i<36;i++)if(inv.getItem(i).is(full?Items.WATER_BUCKET:Items.BUCKET))return i;
        return mc.player.getOffhandItem().is(full?Items.WATER_BUCKET:Items.BUCKET)?40:-1;
    }
    private static int bucketCount(Minecraft mc,boolean full){
        int n=0;var inv=mc.player.getInventory();
        for(int i=0;i<36;i++){ItemStack st=inv.getItem(i);if(st.is(full?Items.WATER_BUCKET:Items.BUCKET))n+=st.getCount();}
        ItemStack off=mc.player.getOffhandItem();if(off.is(full?Items.WATER_BUCKET:Items.BUCKET))n+=off.getCount();
        return n;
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
        if(!full)point=point.add(0,.27,0);
        if(!look(mc,point,false))return false;
        BlockHitResult h=currentRay(mc,!full);
        if(!isHit(h,aim)||(full&&face!=null&&h.getDirection()!=face))return false;
        mc.gameMode.useItem(mc.player,hand);return true;
    }
    private static Direction sideToward(BlockPos block,BlockPos adjacent){
        for(Direction d:HORIZONTAL)if(block.getX()+d.getStepX()==adjacent.getX()&&block.getZ()+d.getStepZ()==adjacent.getZ())return d;
        return Direction.UP;
    }
    private static void abandonWater(Minecraft mc,String reason){
        // A failed setup before leaving safe ground may be replanned. Once water is
        // placed or a fall begins, stop rather than abandon a bucket/unsafe position.
        if(!waterPlaced&&!waterEntered&&mc.player.onGround()&&!mc.player.isInWater()){
            blocked.add(waterStep);keys(mc,false,false);restoreSlot(mc);
            phase=Phase.NAVIGATE;clearRoute();waterStep=null;waterSource=null;waterDestination=null;
            waterAttempted=false;climbCrossing=false;lastProgress=System.currentTimeMillis();status=reason;
        }else fail(mc,reason);
    }
    private static boolean clutchLook(Minecraft mc,Vec3 landing){
        Vec3 d=landing.subtract(mc.player.getEyePosition());
        double horizontal=Math.hypot(d.x,d.z);
        if(horizontal<.10){
            // Directly over the landing block: preserve yaw, aim straight down.
            float delta=89.8f-mc.player.getXRot();
            pitchVelocity=approachAngle(delta,pitchVelocity,30);
            mc.player.setXRot(clamp(mc.player.getXRot()+pitchVelocity,-90,90));
            return mc.player.getXRot()>85;
        }
        // Aim at the actual top face throughout the approach and the fall.
        return look(mc,landing,false);
    }
    private static void waterTick(Minecraft mc,long now){
        if(waterStep==null||waterSource==null){fail(mc,"Missing water state");return;}
        if(now>waterDeadline){abandonWater(mc,"Water action timed out; recover bucket manually if needed");return;}
        if(mc.player.isInLava()){fail(mc,"Lava during water action");return;}
        if(phase==Phase.RETRIEVE){
            status="Recovering water";keys(mc,false,false);
            if(bucketCount(mc,true)>=fullBucketsBefore&&!sourceWater(mc,waterSource)){waterDone(mc);return;}
            if(now>=nextAction&&sourceWater(mc,waterSource)&&useBucket(mc,waterSource,false,null))nextAction=now+400;
            return;
        }
        if(waterAttempted&&sourceWater(mc,waterSource))waterPlaced=true;
        if(!waterPlaced&&waterAttempted&&now>=nextAction+900&&findBucket(mc,true)<0){
            abandonWater(mc,"Water placement not confirmed");return;
        }
        if(waterStep.action==Action.DROP){
            status="Water clutch / look down";
            Vec3 landing=Vec3.atCenterOf(waterSource.below()).add(0,.499,0);
            Vec3 delta=mc.player.position().subtract(feet(waterDestination));
            double horizontal=Math.hypot(delta.x,delta.z);
            if(!waterPlaced){
                if(bucketHand(mc,true)==null){keys(mc,false,false);return;}
                if(!waterEntered&&mc.player.onGround()&&!validDrop(mc,waterStep.from,waterStep.to)){
                    abandonWater(mc,"Drop no longer safe");return;
                }
                boolean aimed=clutchLook(mc,landing);
                BlockHitResult ray=currentRay(mc,false);
                // No horizontal movement or sprint while performing the actual clutch.
                if(now>=nextAction&&mc.player.getEyePosition().distanceTo(landing)<REACH
                        &&isHit(ray,waterSource.below())&&ray.getDirection()==Direction.UP){
                    keys(mc,false,false);
                    InteractionHand hand=bucketHand(mc,true);
                    if(hand!=null){mc.gameMode.useItem(mc.player,hand);waterAttempted=true;nextAction=now+350;}
                    return;
                }
                if(mc.player.onGround()&&mc.player.position().y<waterStep.from.getY()-.8&&!waterAttempted){
                    fail(mc,"Landed before water could be placed");return;
                }
                // Reach the broad shaft at walking speed, look downward before leaving its lip,
                // and stop at the middle of the landing column rather than overshooting it.
                keys(mc,aimed&&horizontal>.26&&mc.player.getXRot()>55,false);
            }else{
                clutchLook(mc,landing);
                if(horizontal>.52&&!mc.player.isInWater()&&mc.player.getXRot()>45){
                    Vec3 d=landing.subtract(mc.player.getEyePosition());
                    float yaw=(float)(Math.toDegrees(Math.atan2(d.z,d.x))-90);
                    keys(mc,Math.abs(wrap(yaw-mc.player.getYRot()))<12,false);
                }else keys(mc,false,false);
            }
            if(!mc.player.onGround()||horizontal<.35)waterEntered=true;
            if(waterPlaced&&(mc.player.isInWater()||mc.player.onGround())&&Math.abs(delta.y)<1.15&&horizontal<.65){
                keys(mc,false,false);phase=Phase.RETRIEVE;waterDeadline=now+8500;nextAction=0;
            }
        }else{
            // The side of the upper ledge is the placement face. Source water must
            // occupy the adjacent empty column, not the top/underside of the wall.
            BlockPos wall=waterDestination.below();
            Direction face=sideToward(wall,waterSource);
            if(!waterPlaced){
                status="Water climb / placing bucket";keys(mc,false,false);
                if(now>=nextAction&&useBucket(mc,wall,true,face)){waterAttempted=true;nextAction=now+400;}
                return;
            }
            status="Water climb / swimming";
            if(mc.player.onGround()&&mc.player.blockPosition().equals(waterDestination)){
                keys(mc,false,false);phase=Phase.RETRIEVE;waterDeadline=now+8500;nextAction=0;return;
            }
            if(mc.player.isInWater())waterEntered=true;
            double y=mc.player.position().y;
            // Keep the jump input held while swimming; do not keep turning back toward
            // the column after starting the final crossing onto the ledge.
            if(y>=waterDestination.getY()-.7)climbCrossing=true;
            else if(climbCrossing&&y<waterDestination.getY()-1.6&&mc.player.isInWater())climbCrossing=false;
            if(climbCrossing){
                walk(mc,waterDestination,true,false);
                return;
            }
            double dx=mc.player.position().x-(waterStep.from.getX()+.5),
                   dz=mc.player.position().z-(waterStep.from.getZ()+.5);
            if(Math.hypot(dx,dz)>.58){
                BlockPos column=new BlockPos(waterStep.from.getX(),mc.player.blockPosition().getY(),waterStep.from.getZ());
                walk(mc,column,mc.player.isInWater(),false);
            }else if(mc.player.isInWater()){
                // Look towards the wall in preparation for crossing, but swim vertically.
                look(mc,feet(waterDestination).add(0,.5,0),true);keys(mc,false,true);
            }else{
                // Water needs time to flow down from the source.
                keys(mc,false,false);
            }
        }
    }
    private static void waterDone(Minecraft mc){
        keys(mc,false,false);restoreSlot(mc);waterStep=null;waterSource=null;waterDestination=null;
        clearRoute();waterAttempted=false;waterPlaced=false;waterEntered=false;climbCrossing=false;
        phase=Phase.NAVIGATE;
        lastProgress=System.currentTimeMillis();waterCooldownUntil=lastProgress+900;
    }
}

