package ro.totemflip;

import java.util.Locale;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.EntityHitResult;

/** Displays only health data already available in the local client for the crosshair target. */
public final class EnemyHealthHud implements ClientModInitializer {
    @Override public void onInitializeClient() {
        HudElementRegistry.attachElementAfter(VanillaHudElements.CROSSHAIR,
            Identifier.fromNamespaceAndPath("totemflip","enemy_health"),(graphics,delta)->render(graphics));
        System.out.println("[DonutTools] Enemy Health HUD registered");
    }
    private static void render(GuiGraphicsExtractor g) {
        Minecraft mc=Minecraft.getInstance();
        if(!DonutTools.enemyHealth||mc.player==null||mc.level==null||mc.gui.screen()!=null) return;
        if(!(mc.hitResult instanceof EntityHitResult hit)||!(hit.getEntity() instanceof LivingEntity entity)||entity==mc.player||!entity.isAlive())return;
        float hp=entity.getHealth(), max=entity.getMaxHealth();
        if(!Float.isFinite(hp)||!Float.isFinite(max)||max<=0||hp<0)return;
        float ratio=Math.max(0,Math.min(1,hp/max));
        float absorption=entity.getAbsorptionAmount();
        String info=String.format(Locale.ROOT,"%.1f / %.1f HP",hp,max);
        if(Float.isFinite(absorption)&&absorption>0)info+=String.format(Locale.ROOT,"  +%.1f",absorption);
        int w=Math.min(172,g.guiWidth()-20), h=40;
        if(w<90||g.guiHeight()<100)return;
        int x=(g.guiWidth()-w)/2, y=Math.max(12,g.guiHeight()-104);
        int tint=ratio>0.60f?0xFF4FDD79:ratio>0.25f?0xFFFFCB54:0xFFF45858;
        g.fill(x,y,x+w,y+h,0xE6192532);g.outline(x,y,w,h,0xFF627588);
        String name=mc.font.plainSubstrByWidth(entity.getDisplayName().getString(),w-14);
        g.centeredText(mc.font,name,x+w/2,y+5,0xFFFFFFFF);
        g.centeredText(mc.font,mc.font.plainSubstrByWidth(info,w-14),x+w/2,y+16,tint);
        int bx=x+7, by=y+29, barW=w-14;
        g.fill(bx,by,bx+barW,by+5,0xFF394657);
        int amount=Math.round(barW*ratio);if(amount>0)g.fill(bx,by,bx+amount,by+5,tint);
    }
}

