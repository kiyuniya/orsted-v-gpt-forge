package ru.kiyuniya.orsted.client.texture;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.loading.FMLPaths;
import ru.kiyuniya.orsted.OrstedMod;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Создаёт скин формата игрока 64x64 и регистрирует его как динамическую текстуру.
 * Кеш находится в config/orsted/skin-cache — картинки можно вручную открыть и отредактировать.
 */
public final class OrstedSkinGenerator {
    private static final ResourceLocation BASE = new ResourceLocation(OrstedMod.MODID, "generated/orsted_base");
    private static final ResourceLocation CLOAK = new ResourceLocation(OrstedMod.MODID, "generated/orsted_cloak");
    private static boolean baseReady;
    private static boolean cloakReady;
    private static boolean baseFailed;
    private static boolean cloakFailed;

    private OrstedSkinGenerator() {}

    public static ResourceLocation getTexture(boolean wearingCloak) {
        if (wearingCloak && !cloakReady) register(wearingCloak);
        if (!wearingCloak && !baseReady) register(wearingCloak);
        if (wearingCloak ? cloakFailed : baseFailed) {
            return new ResourceLocation("minecraft", "textures/entity/player/wide/steve.png");
        }
        return wearingCloak ? CLOAK : BASE;
    }

    private static void register(boolean wearingCloak) {
        Path directory = FMLPaths.CONFIGDIR.get().resolve("orsted/skin-cache");
        Path file = directory.resolve(wearingCloak ? "orsted_cloak.png" : "orsted_base.png");
        ResourceLocation location = wearingCloak ? CLOAK : BASE;
        try {
            Files.createDirectories(directory);
            boolean valid = false;
            if (Files.exists(file)) {
                try {
                    BufferedImage cached = ImageIO.read(file.toFile());
                    valid = cached != null && cached.getWidth() == 64 && cached.getHeight() == 64;
                } catch (IOException ignored) {
                    valid = false;
                }
            }
            if (!valid) ImageIO.write(createSkin(wearingCloak), "png", file.toFile());
            try (InputStream input = Files.newInputStream(file)) {
                NativeImage nativeImage = NativeImage.read(input);
                Minecraft.getInstance().getTextureManager().register(location, new DynamicTexture(nativeImage));
            }
            if (wearingCloak) cloakReady = true;
            else baseReady = true;
        } catch (IOException | RuntimeException exception) {
            if (wearingCloak) {
                cloakReady = true;
                cloakFailed = true;
            } else {
                baseReady = true;
                baseFailed = true;
            }
        }
    }

    private static BufferedImage createSkin(boolean wearingCloak) {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        Color skin = new Color(225, 203, 188);
        Color hair = new Color(190, 198, 205);
        Color hairLight = new Color(224, 228, 232);
        Color hairShadow = new Color(136, 146, 157);
        Color gold = new Color(224, 184, 61);
        Color pupil = new Color(48, 39, 30);
        Color tunic = new Color(239, 238, 233);
        Color dark = new Color(40, 40, 46);
        Color pants = new Color(43, 43, 49);

        // Лицо и затылок.
        fill(g, 8, 0, 8, 8, hairLight);
        fill(g, 16, 0, 8, 8, hairShadow);
        fill(g, 0, 8, 8, 8, hair);
        fill(g, 8, 8, 8, 8, skin);
        fill(g, 16, 8, 8, 8, hair);
        fill(g, 24, 8, 8, 8, hairShadow);
        fill(g, 8, 8, 8, 2, hairLight);
        // Суровые золотистые глаза с узкими вертикальными зрачками.
        fill(g, 9, 11, 2, 1, gold);
        fill(g, 12, 11, 2, 1, gold);
        fill(g, 10, 11, 1, 2, pupil);
        fill(g, 13, 11, 1, 2, pupil);
        fill(g, 8, 12, 1, 1, new Color(239, 230, 219));
        fill(g, 15, 12, 1, 1, new Color(239, 230, 219));
        fill(g, 8, 13, 1, 1, new Color(209, 207, 201));
        fill(g, 15, 13, 1, 1, new Color(209, 207, 201));
        fill(g, 10, 14, 4, 1, new Color(133, 91, 83));

        // Внешний слой головы: чёлка и боковые пряди.
        fill(g, 40, 0, 8, 8, hairLight);
        fill(g, 48, 0, 8, 8, hairShadow);
        fill(g, 32, 8, 8, 8, hair);
        fill(g, 40, 8, 8, 8, hairLight);
        fill(g, 40, 8, 8, 2, hairShadow);
        fill(g, 40, 10, 2, 5, hairLight);
        fill(g, 43, 10, 2, 4, hair);
        fill(g, 46, 10, 2, 5, hairShadow);
        fill(g, 50, 8, 2, 8, hair);

        // Корпус и ремни.
        fill(g, 16, 16, 16, 16, tunic);
        fill(g, 20, 16, 8, 4, new Color(229, 228, 223));
        fill(g, 16, 20, 4, 12, new Color(216, 215, 210));
        fill(g, 28, 20, 4, 12, new Color(222, 221, 216));
        fill(g, 20, 21, 2, 11, dark);
        fill(g, 26, 21, 2, 11, dark);
        fill(g, 23, 24, 2, 2, new Color(184, 153, 103));
        fill(g, 22, 29, 6, 2, new Color(82, 72, 63));
        fill(g, 32, 20, 8, 12, tunic);

        // Правая и левая руки, белые рукава и тёмные манжеты.
        fill(g, 40, 16, 16, 16, tunic);
        fill(g, 44, 20, 4, 12, new Color(231, 230, 224));
        fill(g, 48, 20, 4, 12, new Color(214, 213, 208));
        fill(g, 44, 29, 4, 3, dark);
        fill(g, 36, 48, 16, 16, tunic);
        fill(g, 40, 52, 4, 12, new Color(231, 230, 224));
        fill(g, 44, 52, 4, 12, new Color(214, 213, 208));
        fill(g, 40, 61, 4, 3, dark);

        // Штаны и обувь.
        fill(g, 0, 16, 16, 16, pants);
        fill(g, 4, 20, 4, 12, new Color(50, 50, 57));
        fill(g, 8, 20, 4, 12, pants);
        fill(g, 0, 32, 16, 16, pants);
        fill(g, 4, 36, 4, 12, pants);
        fill(g, 8, 36, 4, 12, new Color(50, 50, 57));
        fill(g, 4, 44, 4, 4, new Color(25, 25, 30));
        fill(g, 8, 44, 4, 4, new Color(25, 25, 30));

        // Две длинные передние пряди ниже подбородка.
        fill(g, 20, 36, 1, 12, hairShadow);
        fill(g, 21, 36, 1, 10, hairLight);
        fill(g, 27, 36, 1, 12, hairShadow);
        fill(g, 26, 36, 1, 10, hairLight);

        if (wearingCloak) {
            Color fur = new Color(25, 25, 30);
            Color furLight = new Color(58, 57, 63);
            Color cape = new Color(236, 235, 230);
            fill(g, 20, 36, 8, 3, fur);
            fill(g, 20, 36, 2, 2, furLight);
            fill(g, 26, 36, 2, 2, furLight);
            fill(g, 20, 39, 8, 9, cape);
            fill(g, 21, 39, 1, 9, dark);
            fill(g, 26, 39, 1, 9, dark);
            fill(g, 32, 36, 8, 12, cape);
            fill(g, 33, 36, 1, 12, dark);
            fill(g, 38, 36, 1, 12, dark);
            fill(g, 0, 32, 16, 16, new Color(49, 48, 54));
        }
        g.dispose();
        return image;
    }

    private static void fill(Graphics2D graphics, int x, int y, int width, int height, Color color) {
        graphics.setColor(color);
        graphics.fillRect(x, y, width, height);
    }
}
