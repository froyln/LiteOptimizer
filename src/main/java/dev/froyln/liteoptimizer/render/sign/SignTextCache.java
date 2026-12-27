package dev.froyln.liteoptimizer.render.sign;

import java.util.List;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiUtilRenderComponents;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.text.ITextComponent;

/**
 * Caches split and formatted sign lines plus precomputed centered X offsets so
 * {@code TileEntitySignRenderer} avoids calling {@code GuiUtilRenderComponents.splitText} and
 * {@code FontRenderer.getStringWidth} every frame for unchanged signs.
 */
public final class SignTextCache {
    public final ITextComponent[] sourceRefs;
    public final String[] formattedLines;
    public final int[] halfWidths;
    public final boolean unicodeFlag;
    public final boolean bidiFlag;
    public final boolean allEmpty;

    private SignTextCache(
        ITextComponent[] sourceRefs,
        String[] formattedLines,
        int[] halfWidths,
        boolean unicodeFlag,
        boolean bidiFlag,
        boolean allEmpty
    ) {
        this.sourceRefs = sourceRefs;
        this.formattedLines = formattedLines;
        this.halfWidths = halfWidths;
        this.unicodeFlag = unicodeFlag;
        this.bidiFlag = bidiFlag;
        this.allEmpty = allEmpty;
    }

    public boolean matches(ITextComponent[] signText, boolean unicode, boolean bidi) {
        if (this.unicodeFlag != unicode || this.bidiFlag != bidi || signText.length != this.sourceRefs.length) {
            return false;
        }
        for (int i = 0; i < signText.length; i++) {
            if (signText[i] != this.sourceRefs[i]) {
                return false;
            }
        }
        return true;
    }

    public static SignTextCache build(ITextComponent[] signText, FontRenderer fontRenderer) {
        int len = signText.length;
        ITextComponent[] refs = new ITextComponent[len];
        String[] lines = new String[len];
        int[] halfWidths = new int[len];
        boolean empty = true;
        for (int i = 0; i < len; i++) {
            ITextComponent comp = signText[i];
            refs[i] = comp;
            if (comp == null) {
                lines[i] = "";
                continue;
            }
            List<ITextComponent> split = GuiUtilRenderComponents.splitText(comp, 90, fontRenderer, false, true);
            String s = (split != null && !split.isEmpty()) ? split.get(0).getFormattedText() : "";
            lines[i] = s;
            if (!s.isEmpty()) {
                halfWidths[i] = -fontRenderer.getStringWidth(s) / 2;
                empty = false;
            }
        }
        return new SignTextCache(refs, lines, halfWidths, fontRenderer.getUnicodeFlag(), fontRenderer.getBidiFlag(), empty);
    }

    public static void renderCachedText(TileEntitySign te, FontRenderer fontRenderer) {
        ITextComponent[] signText = te.signText;
        if (signText == null || signText.length == 0 || fontRenderer == null) {
            return;
        }
        ISignTextCache holder = (te instanceof ISignTextCache) ? (ISignTextCache) te : null;
        SignTextCache cache = holder != null ? holder.liteoptimizer$getTextCache() : null;
        if (cache == null || !cache.matches(signText, fontRenderer.getUnicodeFlag(), fontRenderer.getBidiFlag())) {
            cache = build(signText, fontRenderer);
            if (holder != null) {
                holder.liteoptimizer$setTextCache(cache);
            }
        }

        int lineBeingEdited = te.lineBeingEdited;
        if (lineBeingEdited < 0 && cache.allEmpty) {
            return;
        }
        int baseY = -signText.length * 5;
        String[] lines = cache.formattedLines;
        int[] halfWidths = cache.halfWidths;
        for (int i = 0; i < lines.length; i++) {
            if (signText[i] == null) {
                continue;
            }
            String s = lines[i];
            int y = i * 10 + baseY;
            if (i == lineBeingEdited) {
                String edited = "> " + s + " <";
                fontRenderer.drawString(edited, -fontRenderer.getStringWidth(edited) / 2, y, 0);
            } else if (!s.isEmpty()) {
                fontRenderer.drawString(s, halfWidths[i], y, 0);
            }
        }
    }
}
