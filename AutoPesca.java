package com.exemplo.autopesca;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.EntityFishHook;
import net.minecraft.util.EnumHand;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.client.event.sound.PlaySoundEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;

@Mod(modid = "autopesca", name = "Auto Pesca", version = "1.0",
        clientSideOnly = true, acceptableRemoteVersions = "*")
public class AutoPesca {
    // Ajustes (20 ticks = 1 segundo)
    private static final double QUEDA_MINIMA = 0.08; // diminua se não detectar a fisgada
    private static final int ESPERA_ASSENTAR = 40;
    private static final int ESPERA_RELANCAR = 30;
    private static final int TEMPO_MAXIMO = 20 * 60;

    private final KeyBinding tecla =
            new KeyBinding("Ligar/desligar Auto Pesca", Keyboard.KEY_J, "Auto Pesca");

    private final KeyBinding teclaDiag =
            new KeyBinding("Diagnostico da pesca", Keyboard.KEY_K, "Auto Pesca");
    private boolean diag;
    private String ultimoDado = "";

    private boolean ligado, mordeu;
    private Entity anzol;
    private double ultimoY;
    private int idade, espera;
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
            mordeu = false;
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
            mordeu = false;
            ultimoY = atual.posY;
            avisar(player, "Anzol: " + atual.getClass().getSimpleName());
            return;
        }

        idade++;
        double queda = ultimoY - atual.posY;
        ultimoY = atual.posY;

        boolean afundou = idade > ESPERA_ASSENTAR && atual.isInWater() && queda > QUEDA_MINIMA;
        if (mordeu || afundou || idade > TEMPO_MAXIMO) {
            usarVara(mc, player); // recolhe
        }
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

    @SubscribeEvent
    public void aoTocarSom(PlaySoundEvent event) {
        if (!ligado || anzol == null || idade <= ESPERA_ASSENTAR || event.getSound() == null) return;
        if (!event.getName().contains("splash")) return;
        double dx = event.getSound().getXPosF() - anzol.posX;
        double dz = event.getSound().getZPosF() - anzol.posZ;
        if (dx * dx + dz * dz < 4) mordeu = true;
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
        mordeu = false;
        idade = 0;
        espera = ESPERA_RELANCAR;
    }

    private void avisar(EntityPlayerSP player, String texto) {
        player.sendStatusMessage(new TextComponentString(texto), true);
    }
}
