package ro.totemflip;

import java.lang.reflect.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;

/** Compatibility bridge: the original implementation is retained byte-for-byte, with its class name relocated. */
public final class ChoiceUI {
    private static boolean tab, wasTab, backspace, wasBackspace;
    private static final Class<?> LEGACY = legacy();
    private static Class<?> legacy() {
        try { return Class.forName("ro.totemflip.LegacyChoiceUI"); }
        catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }
    private static Object invoke(String name, Class<?>[] types, Object... args) {
        try { Method m=LEGACY.getDeclaredMethod(name,types); m.setAccessible(true); return m.invoke(null,args); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException("Legacy selector: " + name,e); }
    }
    private static int field(Class<?> owner, String name) {
        try { Field f=owner.getDeclaredField(name);f.setAccessible(true);return f.getInt(null); }
        catch (ReflectiveOperationException e) { return 0; }
    }
    static int mode() { return field(LEGACY,"mode"); }
    static boolean flipRunning() {
        try { return field(Class.forName("ro.totemflip.TotemFlipMod"),"phase") != 0; }
        catch (ClassNotFoundException e) {return false;}
    }
    private static void setMode(int value) {
        try {Field f=LEGACY.getDeclaredField("mode");f.setAccessible(true);f.setInt(null,value);}
        catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
    }
    public static void tick(Minecraft mc) {
        tab = GLFW.glfwGetKey(mc.getWindow().handle(),GLFW.GLFW_KEY_TAB)==GLFW.GLFW_PRESS;
        backspace = GLFW.glfwGetKey(mc.getWindow().handle(),GLFW.GLFW_KEY_BACKSPACE)==GLFW.GLFW_PRESS;
        boolean pressed=(tab&&!wasTab)||(backspace&&!wasBackspace);wasTab=tab;wasBackspace=backspace;
        DonutTools.tick(mc);
        if (pressed && mc.player!=null) {
            if(mc.gui.screen()==null){
                System.out.println("[DonutTools] Opening unified 7-tool menu (TAB/Backspace)");
                mc.gui.setScreen(new DonutTools.ToolsScreen(0));return;
            }
            if(mc.gui.screen() instanceof DonutTools.ToolsScreen){mc.gui.setScreen(null);return;}
        }
        // Never send either menu key to the old two-choice selector.
        if (!tab && !backspace && !(mc.gui.screen() instanceof DonutTools.ToolsScreen))
            invoke("tick",new Class<?>[]{Minecraft.class},mc);
    }
    public static boolean consumeFinderKey(KeyMapping key) {
        Minecraft mc=Minecraft.getInstance();
        boolean held=GLFW.glfwGetKey(mc.getWindow().handle(),GLFW.GLFW_KEY_TAB)==GLFW.GLFW_PRESS || GLFW.glfwGetKey(mc.getWindow().handle(),GLFW.GLFW_KEY_BACKSPACE)==GLFW.GLFW_PRESS;
        if (held || backspace || tab || mc.gui.screen() instanceof DonutTools.ToolsScreen) {
            while(key.consumeClick()){} return false;
        }
        return Boolean.TRUE.equals(invoke("consumeFinderKey",new Class<?>[]{KeyMapping.class},key));
    }
    public static void extraTick(Minecraft mc) { invoke("extraTick",new Class<?>[]{Minecraft.class},mc); }
    static void toggleFlip(Minecraft mc) {
        mc.gui.setScreen(null);
        if(flipRunning()) {invoke("stopFlip",new Class<?>[]{Minecraft.class,String.class},mc,"Stopped from TAB menu");setMode(0);}
        else invoke("chooseFlip",new Class<?>[0]);
    }
    static void toggleFinder(Minecraft mc) {
        mc.gui.setScreen(null);
        if(mode()==2) {invoke("stopFinder",new Class<?>[]{Minecraft.class},mc);setMode(0);}
        else invoke("chooseFinder",new Class<?>[0]);
    }
}

