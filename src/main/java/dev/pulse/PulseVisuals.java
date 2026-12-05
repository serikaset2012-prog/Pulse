
package dev.pulse;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class PulseVisuals implements ClientModInitializer {
    static final String[] NAMES = {"Круги прыжка", "Трейлы", "Шапка", "Частицы", "HUD"};
    static final boolean[] ON = {true, true, true, true, true};
    static final KeyBinding[] KEYS = new KeyBinding[5];

    record Circle(Vec3d pos, long t) {}
    record Note(String s, long t) {}

    static final List<Circle> circles = new ArrayList<>();
    static final List<Vec3d> trail = new ArrayList<>();
    static final List<Note> notes = new ArrayList<>();
    static boolean wasGround = true;

    static int grad(double offsetMs) {
        double k = Math.sin((System.currentTimeMillis() + offsetMs) / 500.0) * 0.5 + 0.5;
        int r = (int) (255 + (61 - 255) * k);
        int g = (int) (61 + (224 - 61) * k);
        int b = (int) (129 + (255 - 129) * k);
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    static int alpha(int c, float a) {
        return ((int) (Math.max(0, Math.min(1, a)) * 255) << 24) | (c & 0xFFFFFF);
    }

    static void line(VertexConsumer vc, MatrixStack.Entry e, Vec3d a, Vec3d b, int argb) {
        Vec3d d = b.subtract(a);
        if (d.lengthSquared() < 1e-8) return;
        d = d.normalize();
        vc.vertex(e, (float) a.x, (float) a.y, (float) a.z).color(argb).normal(e, (float) d.x, (float) d.y, (float) d.z);
        vc.vertex(e, (float) b.x, (float) b.y, (float) b.z).color(argb).normal(e, (float) d.x, (float) d.y, (float) d.z);
    }

    static void ring(VertexConsumer vc, MatrixStack.Entry e, Vec3d c, double r, int n, double rot, int argb) {
        for (int i = 0; i < n; i++) {
            double a1 = rot + i * Math.PI * 2 / n, a2 = rot + (i + 1) * Math.PI * 2 / n;
            line(vc, e, c.add(Math.cos(a1) * r, 0, Math.sin(a1) * r), c.add(Math.cos(a2) * r, 0, Math.sin(a2) * r), argb);
        }
    }

    @Override
    public void onInitializeClient() {
        for (int i = 0; i < 5; i++) {
            KEYS[i] = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                    "key.pulse." + i, InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_KP_1 + i, "category.pulse"));
        }

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            for (int i = 0; i < 5; i++) {
                while (KEYS[i].wasPressed()) {
                    ON[i] = !ON[i];
                    notes.add(new Note(NAMES[i] + (ON[i] ? " включён" : " выключен"), System.currentTimeMillis()));
                }
            }
            ClientPlayerEntity p = mc.player;
            if (p == null || mc.world == null) return;

            boolean g = p.isOnGround();
            if (ON[0] && wasGround && !g && p.getVelocity().y > 0) {
                circles.add(new Circle(p.getPos(), System.currentTimeMillis()));
            }
            wasGround = g;

            if (ON[1]) {
                trail.add(p.getPos().add(0, 0.1, 0));
                if (trail.size() > 40) trail.remove(0);
            } else trail.clear();

            if (ON[3]) {
                var rnd = mc.world.random;
                for (int i = 0; i < 2; i++) {
                    mc.world.addParticle(new DustParticleEffect(grad(i * 300) & 0xFFFFFF, 1.0f),
                            p.getX() + (rnd.nextDouble() - 0.5) * 1.2,
                            p.getY() + rnd.nextDouble() * 2.0,
                            p.getZ() + (rnd.nextDouble() - 0.5) * 1.2, 0, 0.02, 0);
                }
            }
        });

        WorldRenderEvents.LAST.register(ctx -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            ClientPlayerEntity p = mc.player;
            MatrixStack ms = ctx.matrixStack();
            VertexConsumerProvider vp = ctx.consumers();
            if (p == null || ms == null || vp == null) return;

            Vec3d cam = ctx.camera().getPos();
            long now = System.currentTimeMillis();
            VertexConsumer vc = vp.getBuffer(RenderLayer.getLines());
            ms.push();
            ms.translate(-cam.x, -cam.y, -cam.z);
            MatrixStack.Entry e = ms.peek();

            if (ON[0]) {
                circles.removeIf(c -> now - c.t() > 900);
                for (Circle c : circles) {
                    float a = (now - c.t()) / 900f;
                    ring(vc, e, c.pos().add(0, 0.03, 0), 0.3 + a * 1.8, 40, 0, alpha(grad(0), 1 - a));
                }
            }

            if (ON[1]) {
                for (int i = 0; i < trail.size() - 1; i++) {
                    line(vc, e, trail.get(i), trail.get(i + 1), alpha(grad(i * 40), (float) i / trail.size()));
                }
            }

            if (ON[2] && !mc.options.getPerspective().isFirstPerson()) {
                float td = mc.getRenderTickCounter().getTickDelta(true);
                Vec3d base = p.getLerpedPos(td).add(0, p.getHeight() + 0.05, 0);
                Vec3d apex = base.add(0, 0.45, 0);
                double rot = now / 600.0;
                double r = 0.55;
                ring(vc, e, base, r, 32, rot, grad(0));
                for (int i = 0; i < 12; i++) {
                    double a = rot + i * Math.PI * 2 / 12;
                    line(vc, e, apex, base.add(Math.cos(a) * r, 0, Math.sin(a) * r), alpha(grad(i * 80), 0.7f));
                }
            }

            ms.pop();
            if (vp instanceof VertexConsumerProvider.Immediate im) im.draw(RenderLayer.getLines());
        });

        HudRenderCallback.EVENT.register((ctx, rtc) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            TextRenderer tr = mc.textRenderer;
            int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
            long now = System.currentTimeMillis();

            if (ON[4]) {
                String t = "Pulse | " + mc.getCurrentFps() + " fps";
                int w = tr.getWidth(t) + 10;
                ctx.fill(6, 6, 6 + w, 22, 0xAA0D0B1F);
                ctx.fill(6, 6, 6 + w, 8, grad(0));
                ctx.drawText(tr, t, 11, 11, 0xFFFFFFFF, true);

                List<String> list = new ArrayList<>();
                for (int i = 0; i < 4; i++) if (ON[i]) list.add(NAMES[i]);
                list.sort(Comparator.comparingInt((String s) -> tr.getWidth(s)).reversed());
                int y = 6;
                for (int i = 0; i < list.size(); i++) {
                    int tw = tr.getWidth(list.get(i)) + 8;
                    ctx.fill(sw - tw - 6, y, sw - 3, y + 12, 0xAA0D0B1F);
                    ctx.fill(sw - 3, y, sw - 1, y + 12, grad(i * 200));
                    ctx.drawText(tr, list.get(i), sw - tw - 2, y + 2, grad(i * 200), true);
                    y += 12;
                }
            }

            notes.removeIf(n -> now - n.t() > 2500);
            for (int i = 0; i < notes.size(); i++) {
                Note n = notes.get(i);
                int w = tr.getWidth(n.s()) + 14, y = sh - 50 - i * 22, x = sw - w - 8;
                ctx.fill(x, y, x + w, y + 18, 0xCC0D0B1F);
                ctx.fill(x, y, x + 2, y + 18, grad(0));
                ctx.drawText(tr, n.s(), x + 8, y + 5, 0xFFFFFFFF, true);
            }
        });
    }
}

Напиши «готово», и я пришлю файл 4, последний: он запускает сборку jar.
