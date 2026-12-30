package com.exemplo.autopesca;

import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.InventoryEffectRenderer;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.projectile.EntityFishHook;
import net.minecraft.network.play.client.CPacketPlayer;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.config.Config;
import net.minecraftforge.common.config.ConfigManager;
import net.minecraftforge.fml.client.event.ConfigChangedEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;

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

    private float miraYaw, miraPitch; // para onde você olhava ao ligar o J

    private boolean ligado;
    private Entity anzol;
    private int idade, espera;
    private int atraso = -1;
    private int foraDaAgua;
    private Entity anzolAntigo; // anzol já recolhido, que deve ser ignorado

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        ClientRegistry.registerKeyBinding(tecla);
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
            anzol = null;
            espera = 10; // meio segundo depois de fechar a batalha ou o menu
            return;
        }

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
            foraDaAgua = 0;
        }
        idade++;
        foraDaAgua = naAgua(mc, atual) ? 0 : foraDaAgua + 1;
        // anzol preso num item, ou parado fora da água por 3 s
        boolean preso = (idade > 20 && pegouItem(mc, atual)) || foraDaAgua > 60;

        // Campo 7 do anzol: -1 = esperando, 0 = mexendo, 1 = "!"
        if (atraso < 0 && estadoDoAnzol(atual) >= 1) {
            atraso = Ajustes.atrasoFisgada;
        }

        if (preso || atraso == 0 || idade > Ajustes.tempoMaximoSegundos * 20) {
            anzolAntigo = atual;
            usarVara(mc, player);
            espera = Ajustes.esperaLancar;
        } else if (atraso > 0) {
            atraso--;
        }
    }

    // Telas em que a pesca continua: ESC e inventário (inclusive o do Pixelmon)
    private boolean telaLiberada(GuiScreen tela) {
        return tela instanceof GuiIngameMenu
                || tela instanceof InventoryEffectRenderer
                || tela.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT).contains("inventory");
    }

    private boolean naAgua(Minecraft mc, Entity e) {
        BlockPos pos = new BlockPos(e);
        return mc.world.getBlockState(pos).getMaterial() == Material.WATER
                || mc.world.getBlockState(pos.down()).getMaterial() == Material.WATER;
    }

    private boolean pegouItem(Minecraft mc, Entity anzolAtual) {
        for (Entity e : mc.world.loadedEntityList) {
            if (e instanceof EntityItem && !e.isDead && e.getDistanceSq(anzolAtual) < 1) return true;
        }
        return false;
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
