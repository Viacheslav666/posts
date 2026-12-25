package ru.posts.cover.render;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import javax.imageio.ImageIO;
import ru.posts.cover.CoverCanvas;
import ru.posts.cover.model.CoverDocument;
import ru.posts.cover.model.CoverWidget;
import ru.posts.cover.model.ResolvedWidget;
import ru.posts.cover.resolve.CoverWidgetResolver;
import ru.posts.cover.ssrf.CoverSafeFetcher;

/** Java2D compositor: background + widgets in layer order, 1920x768 PNG. */
public class CoverRenderer {

    private final CoverWidgetResolver resolver;
    private final CoverSafeFetcher fetcher;

    public CoverRenderer(CoverWidgetResolver resolver, CoverSafeFetcher fetcher) {
        this.resolver = resolver;
        this.fetcher = fetcher;
    }

    public byte[] renderPng(String backgroundUrl, CoverDocument document, CoverWidgetResolver.ResolveContext ctx) {
        BufferedImage canvas = new BufferedImage(CoverCanvas.WIDTH, CoverCanvas.HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            paintBackground(g, backgroundUrl);
            List<CoverWidget> widgets = document == null ? List.of() : document.widgets();
            for (CoverWidget widget : widgets) {
                ResolvedWidget resolved;
                try {
                    resolved = resolver.resolve(widget, ctx);
                } catch (ru.posts.cover.vk.CoverVkException ex) {
                    if (ex.rateLimited()) {
                        throw ex;
                    }
                    resolved = ResolvedWidget.text(widget, widget.type());
                } catch (RuntimeException ex) {
                    resolved = ResolvedWidget.text(widget, widget.type());
                }
                paintWidget(g, resolved);
            }
        } finally {
            g.dispose();
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(canvas, "png", out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to encode cover PNG", ex);
        }
    }

    public static BufferedImage readPng(byte[] png) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    private void paintBackground(Graphics2D g, String backgroundUrl) {
        g.setColor(new Color(0x1F2937));
        g.fillRect(0, 0, CoverCanvas.WIDTH, CoverCanvas.HEIGHT);
        BufferedImage image = loadImage(backgroundUrl);
        if (image != null) {
            g.drawImage(image, 0, 0, CoverCanvas.WIDTH, CoverCanvas.HEIGHT, null);
        }
    }

    private void paintWidget(Graphics2D g, ResolvedWidget resolved) {
        CoverWidget widget = resolved.widget();
        switch (widget.type()) {
            case "shape" -> paintShape(g, widget);
            case "icon" -> paintIcon(g, widget);
            case "image" -> paintImage(g, resolved, false);
            case "subscriber" -> paintSubscriber(g, resolved);
            default -> paintTextBlock(g, resolved);
        }
    }

    private void paintShape(Graphics2D g, CoverWidget widget) {
        Color fill = parseColor(widget.prop("fill", "#2563EB"), new Color(0x2563EB));
        float opacity = (float) Math.max(0, Math.min(1, widget.propDouble("opacity", 0.85)));
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, opacity));
        g.setColor(fill);
        String shape = widget.prop("shape", "rounded");
        if ("circle".equals(shape)) {
            g.fill(new Ellipse2D.Double(widget.x(), widget.y(), widget.width(), widget.height()));
        } else if ("rect".equals(shape)) {
            g.fillRect(widget.x(), widget.y(), widget.width(), widget.height());
        } else {
            int radius = widget.propInt("radius", 24);
            g.fill(new RoundRectangle2D.Double(
                    widget.x(), widget.y(), widget.width(), widget.height(), radius, radius));
        }
        g.setComposite(AlphaComposite.SrcOver);
    }

    private void paintIcon(Graphics2D g, CoverWidget widget) {
        Color color = parseColor(widget.prop("color", "#FFFFFF"), Color.WHITE);
        g.setColor(color);
        int x = widget.x();
        int y = widget.y();
        int s = Math.min(widget.width(), widget.height());
        String icon = widget.prop("icon", "star");
        switch (icon) {
            case "heart" -> {
                g.fillOval(x, y + s / 5, s / 2, s / 2);
                g.fillOval(x + s / 2, y + s / 5, s / 2, s / 2);
                int[] xs = {x, x + s / 2, x + s};
                int[] ys = {y + s / 2, y + s, y + s / 2};
                g.fillPolygon(xs, ys, 3);
            }
            case "check" -> {
                g.setStroke(new java.awt.BasicStroke(Math.max(4, s / 10f)));
                g.drawLine(x + s / 6, y + s / 2, x + s / 2, y + 5 * s / 6);
                g.drawLine(x + s / 2, y + 5 * s / 6, x + 5 * s / 6, y + s / 5);
            }
            case "clock" -> {
                g.setStroke(new java.awt.BasicStroke(Math.max(3, s / 16f)));
                g.drawOval(x + 2, y + 2, s - 4, s - 4);
                g.drawLine(x + s / 2, y + s / 2, x + s / 2, y + s / 4);
                g.drawLine(x + s / 2, y + s / 2, x + 3 * s / 4, y + s / 2);
            }
            default -> {
                int[] xs = new int[10];
                int[] ys = new int[10];
                for (int i = 0; i < 10; i++) {
                    double angle = Math.toRadians(-90 + i * 36);
                    double radius = i % 2 == 0 ? s / 2.0 : s / 4.5;
                    xs[i] = x + s / 2 + (int) Math.round(Math.cos(angle) * radius);
                    ys[i] = y + s / 2 + (int) Math.round(Math.sin(angle) * radius);
                }
                g.fillPolygon(xs, ys, 10);
            }
        }
    }

    private void paintSubscriber(Graphics2D g, ResolvedWidget resolved) {
        CoverWidget widget = resolved.widget();
        int size = Math.min(widget.height(), 160);
        BufferedImage avatar = decode(resolved.imageBytes());
        if (avatar != null) {
            BufferedImage circle = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            Graphics2D cg = circle.createGraphics();
            cg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            cg.setClip(new Ellipse2D.Double(0, 0, size, size));
            cg.drawImage(avatar, 0, 0, size, size, null);
            cg.dispose();
            g.drawImage(circle, widget.x(), widget.y(), null);
        } else {
            g.setColor(new Color(0x4B5563));
            g.fillOval(widget.x(), widget.y(), size, size);
        }
        paintTextAt(
                g,
                widget,
                resolved.text(),
                resolved.secondaryText(),
                widget.x() + size + 16,
                widget.y(),
                widget.width() - size - 16,
                widget.height());
    }

    private void paintImage(Graphics2D g, ResolvedWidget resolved, boolean circle) {
        BufferedImage image = decode(resolved.imageBytes());
        CoverWidget widget = resolved.widget();
        if (image == null) {
            paintTextBlock(g, resolved);
            return;
        }
        if (circle) {
            g.setClip(new Ellipse2D.Double(widget.x(), widget.y(), widget.width(), widget.height()));
        }
        g.drawImage(image, widget.x(), widget.y(), widget.width(), widget.height(), null);
        g.setClip(null);
    }

    private void paintTextBlock(Graphics2D g, ResolvedWidget resolved) {
        CoverWidget widget = resolved.widget();
        if (widget.propBool("background", false) || widget.props().containsKey("fill")) {
            Color fill = parseColor(widget.prop("fill", "#000000"), new Color(0, 0, 0, 90));
            float opacity = (float) widget.propDouble("opacity", 0.35);
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, opacity));
            g.setColor(fill);
            g.fillRoundRect(widget.x(), widget.y(), widget.width(), widget.height(), 16, 16);
            g.setComposite(AlphaComposite.SrcOver);
        }
        paintTextAt(
                g,
                widget,
                resolved.text(),
                resolved.secondaryText(),
                widget.x(),
                widget.y(),
                widget.width(),
                widget.height());
    }

    private void paintTextAt(
            Graphics2D g, CoverWidget widget, String text, String secondary, int x, int y, int w, int h) {
        Color color = parseColor(widget.prop("color", "#FFFFFF"), Color.WHITE);
        int size = widget.propInt("fontSize", 36);
        String family = widget.prop("font", "SansSerif");
        int style = widget.propBool("bold", true) ? Font.BOLD : Font.PLAIN;
        g.setFont(new Font(family, style, Math.max(12, size)));
        g.setColor(color);
        String align = widget.prop("align", "left");
        int textY = y + Math.min(h - 8, size + 8);
        drawAligned(g, text == null ? "" : text, x + 8, textY, w - 16, align);
        if (secondary != null && !secondary.isBlank()) {
            g.setFont(new Font(family, Font.PLAIN, Math.max(12, size * 2 / 3)));
            drawAligned(g, secondary, x + 8, textY + size, w - 16, align);
        }
    }

    private static void drawAligned(Graphics2D g, String text, int x, int y, int w, String align) {
        int textWidth = g.getFontMetrics().stringWidth(text);
        int drawX = x;
        if ("center".equals(align)) {
            drawX = x + Math.max(0, (w - textWidth) / 2);
        } else if ("right".equals(align)) {
            drawX = x + Math.max(0, w - textWidth);
        }
        g.drawString(text, drawX, y);
    }

    private BufferedImage loadImage(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            byte[] bytes;
            if (url.startsWith("data:image/")) {
                int comma = url.indexOf(',');
                bytes = Base64.getDecoder().decode(url.substring(comma + 1));
            } else {
                bytes = fetcher.fetchBytes(url);
            }
            return decode(bytes);
        } catch (Exception ex) {
            return null;
        }
    }

    private static BufferedImage decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException ex) {
            return null;
        }
    }

    static Color parseColor(String raw, Color fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            String value = raw.trim();
            if (value.startsWith("#") && value.length() == 7) {
                return Color.decode(value);
            }
            if (value.startsWith("#") && value.length() == 9) {
                int r = Integer.parseInt(value.substring(1, 3), 16);
                int g = Integer.parseInt(value.substring(3, 5), 16);
                int b = Integer.parseInt(value.substring(5, 7), 16);
                int a = Integer.parseInt(value.substring(7, 9), 16);
                return new Color(r, g, b, a);
            }
        } catch (RuntimeException ignored) {
            return fallback;
        }
        return fallback;
    }
}
