package dev.pulse;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class PulseVisuals implements ClientModInitializer {
    static final String[] NAMES = {"Круги прыжка", "Трейлы", "Шапка", "Частицы", "HUD"};
    static final boolean[] ON = {true, true, true, true, true};
    static KeyBinding OPEN;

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

    static void toggle(int i) {
        ON[i] = !ON[i];
        notes.add(new Note(NAMES[i] + (ON[i] ? " включён" : " выключен"), System.currentTimeMillis()));
    }

    /** Меню на правый Shift: клик по строке включает/выключает модуль. */
    static class MenuScreen extends Screen {
        static final int W = 170, ROW = 22;

        MenuScreen() {
            super(Text.literal("Pulse"));
        }

        int left() {
            return (width - W) / 2;
        }

        int top() {
            return (height - (NAMES.length * ROW + 30)) / 2;
        }

        @Override
        public void render(DrawContext ctx, int mx, int my, float delta) {
            super.render(ctx, mx, my, delta);
            int l = left(), t = top(), h = NAMES.length * ROW + 30;
            ctx.fill(l, t, l + W, t + h, 0xDD0D0B1F);
            ctx.fill(l, t, l + W, t + 2, grad(0));
            ctx.drawText(textRenderer, "Pulse Visuals", l + 8, t + 9, 0xFFFFFFFF, true);
            for (int i = 0; i < NAMES.length; i++) {
                int y = t + 26 + i * ROW;
                boolean hover = mx >= l && mx <= l + W && my >= y && my < y + ROW - 2;
                int bg = ON[i] ? alpha(grad(i * 200), 0.45f) : (hover ? 0x55FFFFFF : 0x33FFFFFF);
                ctx.fill(l + 4, y, l + W - 4, y + ROW - 2, bg);
                ctx.drawText(textRenderer, NAMES[i], l + 10, y + 7, 0xFFFFFFFF, true);
                String s = ON[i] ? "ВКЛ" : "ВЫКЛ";
                ctx.drawText(textRenderer, s, l + W - 10 - textRenderer.getWidth(s), y + 7,
                        ON[i] ? 0xFFFFFFFF : 0xFF9B94C4, true);
            }
        }

        @Override
        public boolean mouseClicked(double mx, double my, int button) {
            int l = left(), t = top();
            for (int i = 0; i < NAMES.length; i++) {
                int y = t + 26 + i * ROW;
                if (mx >= l + 4 && mx <= l + W - 4 && my >= y && my < y + ROW - 2) {
                    toggle(i);
                    return true;
                }
            }
            return super.mouseClicked(mx, my, button);
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == GLFW.GLFW_KEY_RIGHT_SHIFT) {
                close();
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }

        @Override
        public boolean shouldPause() {
            return false;
        }
    }

    @Override
    public void onInitializeClient() {
        OPEN = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.pulse.menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, "category.pulse"));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (OPEN.wasPressed()) {
                if (mc.currentScreen == null) mc.setScreen(new MenuScreen());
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
            ms.tra
