package com.exemplo.autopesca;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.EntityFishHook;
import net.minecraft.util.EnumHand;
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
        @Config.RangeInt(min = 10, max = 200)
        public static int esperaRelancar = 30;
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

    private final KeyBinding teclaDiag =
            new KeyBinding("Diagnostico da pesca", Keyboard.KEY_K, "Auto Pesca");
    private boolean diag;
    private String ultimoDado = "";

    private boolean ligado;
    private Entity anzol;
    private int idade, espera;
    private int atraso = -1;
    private float miraYaw, miraPitch; // para onde você olhava ao ligar

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        ClientRegistry.registerKeyBinding(tecla);
        ClientRegistry.registerKeyBinding(teclaDiag);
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

        while (teclaDiag.isPressed()) {
            diag = !diag;
            ligado = false; // no diagnóstico você pesca manualmente
            ultimoDado = "";
            avisar(player, diag ? "Diagnostico LIGADO" : "Diagnostico DESLIGADO");
        }
        if (diag) diagnosticar(mc, player);

        while (tecla.isPressed()) {
            ligado = !ligado;
            anzol = null;
            espera = 10;
            miraYaw = player.rotationYaw;
            miraPitch = player.rotationPitch;
            avisar(player, ligado ? "Auto Pesca LIGADA" : "Auto Pesca DESLIGADA");
        }

        // Pausa em menus e batalhas
        if (!ligado) return;
        if (mc.currentScreen != null) {
            anzol = null;
            espera = 60; // espera 3 s depois de fechar a batalha ou o menu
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
            usarVara(mc, player); // lança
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
            usarVara(mc, player); // recolhe
        } else if (atraso > 0) {
            atraso--;
        }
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

    // Mostra no chat os dados do anzol sempre que mudarem
    private void diagnosticar(Minecraft mc, EntityPlayerSP player) {
        Entity e = procurarAnzol(mc, player);
        if (e == null || e.getDataManager().getAll() == null) return;
        StringBuilder dados = new StringBuilder(e.getClass().getSimpleName());
        for (net.minecraft.network.datasync.EntityDataManager.DataEntry<?> d : e.getDataManager().getAll()) {
            int id = d.getKey().getId();
            if (id > 5) dados.append(" [").append(id).append('=').append(d.getValue()).append(']');
        }
        String texto = dados.toString();
        if (!texto.equals(ultimoDado)) {
            ultimoDado = texto;
            player.sendMessage(new TextComponentString(texto));
        }
    }

    private Entity procurarAnzol(Minecraft mc, EntityPlayerSP player) {
        Entity melhor = null;
        double menor = 1024; // 32 blocos
        for (Entity e : mc.world.loadedEntityList) {
            if (e.isDead) continue;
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
        player.rotationYaw = miraYaw; // volta a mirar na água
        player.rotationPitch = miraPitch;
        mc.playerController.processRightClick(player, mc.world, EnumHand.MAIN_HAND);
        player.swingArm(EnumHand.MAIN_HAND);
        anzol = null;
        idade = 0;
        espera = Ajustes.esperaRelancar;
    }

    private void avisar(EntityPlayerSP player, String texto) {
        player.sendStatusMessage(new TextComponentString(texto), true);
    }
}
