package com.exemplo.autopesca;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.InventoryEffectRenderer;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.EntityFishHook;
import net.minecraft.network.play.client.CPacketPlayer;
import net.minecraft.util.EnumHand;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.config.Config;
import net.minecraftforge.common.config.ConfigManager;
import net.minecraftforge.fml.client.event.ConfigChangedEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;

@Mod(modid = "autopesca", name = "Auto Pesca", version = "1.0",
        clientSideOnly = true, acceptableRemoteVersions = "*")
public class AutoPesca {
    // Aparece em Mods > Auto Pesca > Config (20 ticks = 1 segundo)
    @Config(modid = "autopesca")
    public static class Ajustes {
        @Config.Comment("Ticks de espera entre o ! e o recolhimento")
        @Config.RangeInt(min = 0, max = 20)
        public static int atrasoFisgada = 4;
        @Config.Comment("Ticks entre recolher e lancar de novo")
        @Config.RangeInt(min = 1, max = 200)
        public static int esperaLancar = 4;
        @Config.RangeInt(min = 10, max = 300)
        public static int tempoMaximoSegundos = 60;
    }

    @SubscribeEvent
    public void aoMudarConfig(ConfigChangedEvent.OnConfigChangedEvent event) {
        if (event.getModID().equals("autopesca")) {
            ConfigManager.sync("autopesca", Config.Type.INSTANCE);
        }
    }

    private final KeyBinding tecla =
            new KeyBinding("Ligar/desligar Auto Pesca", Keyboard.KEY_J, "Auto Pesca");

    // Auto batalha: tecla L ensina onde tocar
    private final KeyBinding teclaAprender =
            new KeyBinding("Aprender cliques da batalha", Keyboard.KEY_L, "Auto Pesca");
    private final Properties cliques = new Properties();
    private int passo; // 0 = normal, 1 = esperando o golpe, 2 = esperando o Descartar Tudo
    private int tempoTela;
    private float miraYaw, miraPitch; // para onde você olhava ao ligar o J

    private boolean ligado;
    private Entity anzol;
    private int idade, espera;
    private int atraso = -1;
    private Entity anzolAntigo; // anzol já recolhido, que deve ser ignorado

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        ClientRegistry.registerKeyBinding(tecla);
        ClientRegistry.registerKeyBinding(teclaAprender);
        try (InputStream in = new FileInputStream(arquivoCliques())) {
            cliques.load(in);
        } catch (IOException e) {
            // ainda não foi ensinado
        }
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void aoTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayerSP player = mc.player;
        if (player == null || mc.world == null) {
            ligado = false;
            return;
        }

        while (teclaAprender.isPressed()) {
            passo = 1;
            ligado = false;
            cliques.clear();
            avisar(player, "Na batalha, toque no golpe. Depois, em Descartar Tudo");
        }

        while (tecla.isPressed()) {
            ligado = !ligado;
            miraYaw = player.rotationYaw;
            miraPitch = player.rotationPitch;
            anzol = null;
            espera = 10;
            avisar(player, ligado ? "Auto Pesca LIGADA" : "Auto Pesca DESLIGADA");
        }

        // Pausa em menus e batalhas
        if (!ligado) return;
        if (mc.currentScreen != null && !telaLiberada(mc.currentScreen)) {
            clicarNaTela(mc.currentScreen);
            anzol = null;
            espera = 10; // meio segundo depois de fechar a batalha ou o menu
            return;
        }

        tempoTela = 0;

        String item = String.valueOf(player.getHeldItemMainhand().getItem().getRegistryName());
        if (!item.equals("pixelmon:super_rod")) return;

        if (espera > 0) {
            espera--;
            return;
        }

        Entity atual = procurarAnzol(mc, player);
        if (atual == null) {
            // volta a mirar na água e avisa o servidor antes de lançar
            player.rotationYaw = miraYaw;
            player.rotationPitch = miraPitch;
            player.connection.sendPacket(new CPacketPlayer.Rotation(miraYaw, miraPitch, player.onGround));
            usarVara(mc, player);
            espera = 30; // tempo para o anzol aparecer, mesmo com ping alto
            return;
        }

        if (atual != anzol) {
            anzol = atual;
            idade = 0;
            atraso = -1;
        }
        idade++;

        // Campo 7 do anzol: -1 = esperando, 0 = mexendo, 1 = "!"
        if (atraso < 0 && estadoDoAnzol(atual) >= 1) {
            atraso = Ajustes.atrasoFisgada;
        }

        if (atraso == 0 || idade > Ajustes.tempoMaximoSegundos * 20) {
            anzolAntigo = atual;
            usarVara(mc, player);
            espera = Ajustes.esperaLancar;
        } else if (atraso > 0) {
            atraso--;
        }
    }

    private File arquivoCliques() {
        return new File(Loader.instance().getConfigDir(), "autopesca_cliques.properties");
    }

    // Grava onde você tocou enquanto está ensinando
    @SubscribeEvent
    public void aoClicar(GuiScreenEvent.MouseInputEvent.Pre event) {
        if (passo == 0 || Mouse.getEventButton() != 0 || !Mouse.getEventButtonState()) return;
        GuiScreen tela = event.getGui();
        if (telaLiberada(tela) || tela instanceof GuiChat) return;

        String classe = tela.getClass().getName();
        if (passo == 2 && classe.equals(cliques.getProperty("tela1"))) return;

        Minecraft mc = Minecraft.getMinecraft();
        cliques.setProperty("tela" + passo, classe);
        cliques.setProperty("x" + passo, String.valueOf(Mouse.getEventX() / (double) mc.displayWidth));
        cliques.setProperty("y" + passo, String.valueOf(Mouse.getEventY() / (double) mc.displayHeight));
        try (OutputStream out = new FileOutputStream(arquivoCliques())) {
            cliques.store(out, "Auto Pesca");
        } catch (IOException e) {
            avisar(mc.player, "Nao consegui salvar os cliques");
        }
        avisar(mc.player, passo == 1 ? "Golpe salvo!" : "Descartar Tudo salvo!");
        passo = passo == 1 ? 2 : 0;
    }

    // Repete o toque salvo quando a tela da batalha ou das moedas está aberta
    private void clicarNaTela(GuiScreen tela) {
        String classe = tela.getClass().getName();
        int n = classe.equals(cliques.getProperty("tela1")) ? 1
                : classe.equals(cliques.getProperty("tela2")) ? 2 : 0;
        if (n == 0) {
            tempoTela = 0;
            return;
        }
        if (++tempoTela < 30) return; // toca a cada 1,5 s
        tempoTela = 0;

        Minecraft mc = Minecraft.getMinecraft();
        int px = (int) (Double.parseDouble(cliques.getProperty("x" + n)) * mc.displayWidth);
        int py = (int) (Double.parseDouble(cliques.getProperty("y" + n)) * mc.displayHeight);
        int x = px * tela.width / mc.displayWidth;
        int y = tela.height - py * tela.height / mc.displayHeight - 1;
        Mouse.setCursorPosition(px, py);
        try {
            ObfuscationReflectionHelper.findMethod(GuiScreen.class, "func_73864_a",
                    void.class, int.class, int.class, int.class).invoke(tela, x, y, 0);
            ObfuscationReflectionHelper.findMethod(GuiScreen.class, "func_146286_b",
                    void.class, int.class, int.class, int.class).invoke(tela, x, y, 0);
        } catch (ReflectiveOperationException e) {
            avisar(mc.player, "Erro ao tocar na tela");
        }
    }

    // Telas em que a pesca continua: ESC e inventário (inclusive o do Pixelmon)
    private boolean telaLiberada(GuiScreen tela) {
        return tela instanceof GuiIngameMenu
                || tela instanceof InventoryEffectRenderer
                || tela.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT).contains("inventory");
    }

    private int estadoDoAnzol(Entity e) {
        if (e.getDataManager().getAll() == null) return -1;
        for (net.minecraft.network.datasync.EntityDataManager.DataEntry<?> d : e.getDataManager().getAll()) {
            if (d.getKey().getId() == 7 && d.getValue() instanceof Number) {
                return ((Number) d.getValue()).intValue();
            }
        }
        return -1;
    }

    private Entity procurarAnzol(Minecraft mc, EntityPlayerSP player) {
        Entity melhor = null;
        double menor = 1024; // 32 blocos
        for (Entity e : mc.world.loadedEntityList) {
            if (e.isDead || e == anzolAntigo) continue;
            if (e instanceof EntityFishHook) {
                if (((EntityFishHook) e).getAngler() == player) return e;
                continue;
            }
            String classe = e.getClass().getName().toLowerCase(java.util.Locale.ROOT);
            if (classe.contains("pixelmon") && classe.contains("hook")
                    && e.getDistanceSq(player) < menor) {
                menor = e.getDistanceSq(player);
                melhor = e;
            }
        }
        return melhor;
    }

    private void usarVara(Minecraft mc, EntityPlayerSP player) {
        mc.playerController.processRightClick(player, mc.world, EnumHand.MAIN_HAND);
        player.swingArm(EnumHand.MAIN_HAND);
        anzol = null;
        idade = 0;
    }

    private void avisar(EntityPlayerSP player, String texto) {
        player.sendStatusMessage(new TextComponentString(texto), true);
    }
}
