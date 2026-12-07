package me.jellysquid.mods.sodium.client.gui;

import me.jellysquid.mods.sodium.client.gui.options.*;
import me.jellysquid.mods.sodium.client.gui.options.control.Control;
import me.jellysquid.mods.sodium.client.gui.options.control.ControlElement;
import me.jellysquid.mods.sodium.client.gui.options.storage.OptionStorage;
import me.jellysquid.mods.sodium.client.gui.utils.Drawable;
import me.jellysquid.mods.sodium.client.gui.utils.Element;
import me.jellysquid.mods.sodium.client.gui.widgets.FlatButtonWidget;
import me.jellysquid.mods.sodium.client.util.Dim2i;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiVideoSettings;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import org.apache.logging.log4j.LogManager;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

public class SodiumOptionsGUI extends GuiScreen {

    private final List<Element> children = new CopyOnWriteArrayList<>();

    private final List<OptionPage> pages = new ArrayList<>();

    private final List<ControlElement<?>> controls = new ArrayList<>();
    private final List<Drawable> drawable = new ArrayList<>();

    public final GuiScreen prevScreen;

    private OptionPage currentPage;

    private FlatButtonWidget applyButton, closeButton, undoButton, shaderPacksButton;
    private static final Constructor<? extends GuiScreen> SHADER_PACK_SCREEN = findShaderPackScreen();

    private boolean hasPendingChanges;
    private ControlElement<?> hoveredElement;
    private int scrollOffset;
    private int maxScroll;

    public SodiumOptionsGUI(GuiScreen prevScreen) {
        super();

        this.prevScreen = prevScreen;

        this.pages.add(SodiumGameOptionPages.general());
        this.pages.add(SodiumGameOptionPages.quality());
        this.pages.add(SodiumGameOptionPages.advanced());
        this.pages.add(SodiumGameOptionPages.performance());
        this.pages.add(SodiumGameOptionPages.engine());
    }

    public void setPage(OptionPage page) {
        this.currentPage = page;
        this.scrollOffset = 0;

        this.rebuildGUI();
    }

    @Override
    public void initGui() {
        super.initGui();

        this.rebuildGUI();
    }

    private void rebuildGUI() {
        this.controls.clear();
        this.children.clear();
        this.drawable.clear();

        if (this.currentPage == null) {
            if (this.pages.isEmpty()) {
                throw new IllegalStateException("No pages are available?!");
            }

            // Just use the first page for now
            this.currentPage = this.pages.get(0);
        }

        this.rebuildGUIPages();
        this.rebuildGUIOptions();

        this.undoButton = new FlatButtonWidget(new Dim2i(this.width - 211, this.height - 26, 65, 20), new TextComponentTranslation("sodium.options.buttons.undo").getFormattedText(), this::undoChanges);
        this.applyButton = new FlatButtonWidget(new Dim2i(this.width - 142, this.height - 26, 65, 20), new TextComponentTranslation("sodium.options.buttons.apply").getFormattedText(), this::applyChanges);
        this.closeButton = new FlatButtonWidget(new Dim2i(this.width - 73, this.height - 26, 65, 20), new TextComponentTranslation("gui.done").getFormattedText(), this::onClose);
        this.children.add(this.undoButton);
        this.children.add(this.applyButton);
        this.children.add(this.closeButton);

        if (SHADER_PACK_SCREEN != null) {
            int shaderWidth = Math.min(104, this.width - 225);
            if (shaderWidth >= 20) {
                this.shaderPacksButton = new FlatButtonWidget(new Dim2i(8, this.height - 26,
                        shaderWidth, 20), I18n.format("sodium.options.buttons.shader_packs"),
                        this::openShaderPacks);
                this.children.add(this.shaderPacksButton);
            } else {
                this.shaderPacksButton = null;
            }
        }

        for (Element element : this.children) {
            if (element instanceof Drawable) {
                this.drawable.add((Drawable) element);
            }
        }
    }

    private static Constructor<? extends GuiScreen> findShaderPackScreen() {
        try {
            Class<?> screen = Class.forName("dev.froyln.koris.gui.ShaderPackScreen", false,
                    SodiumOptionsGUI.class.getClassLoader());
            return screen.asSubclass(GuiScreen.class).getConstructor(GuiScreen.class);
        } catch (ClassNotFoundException e) {
            return null;
        } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
            LogManager.getLogger("LiteOptimizer").warn("Incompatible Koris shader pack screen", e);
            return null;
        }
    }

    private void openShaderPacks() {
        if (this.getAllOptions().anyMatch(Option::hasChanged)) {
            return;
        }
        try {
            this.mc.displayGuiScreen(SHADER_PACK_SCREEN.newInstance(this));
        } catch (ReflectiveOperationException | LinkageError e) {
            LogManager.getLogger("LiteOptimizer").warn("Could not open Koris shader packs", e);
        }
    }

    private void rebuildGUIPages() {
        int x = 6;
        int y = 6;

        for (OptionPage page : this.pages) {
            int width = 12 + this.fontRenderer.getStringWidth(page.getNewName().getFormattedText());

            FlatButtonWidget button = new FlatButtonWidget(new Dim2i(x, y, width, 18), page.getNewName(), () -> this.setPage(page));
            button.setSelected(this.currentPage == page);

            x += width + 6;

            this.children.add(button);
        }
    }

    private void rebuildGUIOptions() {
        int x = 6;
        int viewportTop = 28;
        int viewportBottom = Math.max(viewportTop + 18, this.height - 32);

        int contentHeight = 0;
        for (OptionGroup group : this.currentPage.getGroups()) {
            contentHeight += group.getOptions().size() * 18 + 4;
        }
        int viewportHeight = viewportBottom - viewportTop;
        this.maxScroll = Math.max(0, contentHeight - viewportHeight);
        this.scrollOffset = MathHelper.clamp(this.scrollOffset, 0, this.maxScroll);

        int y = viewportTop - this.scrollOffset;

        for (OptionGroup group : this.currentPage.getGroups()) {
            // Add each option's control element
            for (Option<?> option : group.getOptions()) {
                if (y >= viewportTop && y + 18 <= viewportBottom) {
                    Control<?> control = option.getControl();
                    ControlElement<?> element = control.createElement(new Dim2i(x, y, 200, 18));

                    this.controls.add(element);
                    this.children.add(element);
                }

                // Move down to the next option
                y += 18;
            }

            // Add padding beneath each option group
            y += 4;
        }
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float delta) {
        super.drawDefaultBackground();

        this.updateControls();

        for (Drawable drawable : this.drawable) {
            drawable.render(mouseX, mouseY, delta);
        }

        this.hoveredElement = this.getActiveControls()
                .filter(ControlElement::isHovered)
                .findFirst()
                .orElse(null);

        if (this.hoveredElement != null) {
            this.renderOptionTooltip(this.hoveredElement);
        }
    }

    private void updateControls() {
        ControlElement<?> hovered = this.getActiveControls()
                .filter(ControlElement::isHovered)
                .findFirst()
                .orElse(null);

        boolean hasChanges = this.getAllOptions()
                .anyMatch(Option::hasChanged);

        for (OptionPage page : this.pages) {
            for (Option<?> option : page.getOptions()) {
                if (option.hasChanged()) {
                    hasChanges = true;
                }
            }
        }

        this.applyButton.setEnabled(hasChanges);
        this.undoButton.setVisible(hasChanges);
        this.closeButton.setEnabled(!hasChanges);
        if (this.shaderPacksButton != null) {
            this.shaderPacksButton.setEnabled(!hasChanges);
        }

        this.hasPendingChanges = hasChanges;
        this.hoveredElement = hovered;
    }

    private Stream<Option<?>> getAllOptions() {
        return this.pages.stream()
                .flatMap(s -> s.getOptions().stream());
    }

    private Stream<ControlElement<?>> getActiveControls() {
        return this.controls.stream();
    }

    private void renderOptionTooltip(ControlElement<?> element) {
        Dim2i dim = element.getDimensions();

        int textPadding = 3;
        int boxPadding = 3;

        int boxWidth = 200;

        int boxY = dim.getOriginY();
        int boxX = dim.getLimitX() + boxPadding;

        Option<?> option = element.getOption();
        String tooltipText = option.getTooltip().getFormattedText().replace("\\n", "\n");
        List<String> tooltip = new ArrayList<>(this.fontRenderer.listFormattedStringToWidth(tooltipText, boxWidth - (textPadding * 2)));

        OptionImpact impact = option.getImpact();

        if (impact != null) {
            tooltip.add(TextFormatting.GRAY + I18n.format("sodium.options.performance_impact_string", impact.toDisplayString()));
        }

        int boxHeight = (tooltip.size() * 12) + boxPadding;
        int boxYLimit = boxY + boxHeight;
        int boxYCutoff = this.height - 40;

        // Clamp horizontally and vertically inside the screen bounds
        if (boxX + boxWidth > this.width - 4) {
            boxX = Math.max(4, this.width - boxWidth - 4);
        }

        // If the box is going to be cutoff on the Y-axis, move it back up the difference
        if (boxYLimit > boxYCutoff) {
            boxY -= boxYLimit - boxYCutoff;
        }
        if (boxY < 4) {
            boxY = 4;
        }

        this.drawGradientRect(boxX, boxY, boxX + boxWidth, boxY + boxHeight, 0xE0000000, 0xE0000000);

        for (int i = 0; i < tooltip.size(); i++) {
            this.fontRenderer.drawString(tooltip.get(i), boxX + textPadding, boxY + textPadding + (i * 12), 0xFFFFFFFF);
        }
    }
    
    private void applyChanges() {
        final HashSet<OptionStorage<?>> dirtyStorages = new HashSet<>();
        final EnumSet<OptionFlag> flags = EnumSet.noneOf(OptionFlag.class);
        final int prevGuiScale = this.mc.gameSettings.guiScale;

        this.getAllOptions().forEach((option -> {
            if (!option.hasChanged()) {
                return;
            }

            option.applyChanges();

            flags.addAll(option.getFlags());
            dirtyStorages.add(option.getStorage());
        }));

        if (flags.contains(OptionFlag.REQUIRES_RENDERER_RELOAD)) {    	
            this.mc.renderGlobal.loadRenderers();
        }

        if (flags.contains(OptionFlag.REQUIRES_ASSET_RELOAD)) {
            this.mc.getTextureMapBlocks().setMipmapLevels(this.mc.gameSettings.mipmapLevels);
            this.mc.refreshResources();
        }

        for (OptionStorage<?> storage : dirtyStorages) {
            storage.save();
        }

        if (this.mc.gameSettings.guiScale != prevGuiScale && this.mc.currentScreen == this) {
            this.mc.displayGuiScreen(new SodiumOptionsGUI(this.prevScreen));
        }
    }

    private void undoChanges() {
        this.getAllOptions()
                .forEach(Option::reset);
    }

    @Override
    public void keyTyped(char typedChar, int keyCode) {
        if(keyCode == Keyboard.KEY_ESCAPE && !shouldCloseOnEsc()) {
            return;
        } else if (keyCode == Keyboard.KEY_ESCAPE) {
            onClose();
            return;
        }

        if (keyCode == Keyboard.KEY_P && isShiftKeyDown()) {
            this.mc.displayGuiScreen(new GuiVideoSettings(this.prevScreen, this.mc.gameSettings));
        }
    }

    public boolean shouldCloseOnEsc() {
        return !this.hasPendingChanges;
    }

    // We can't override onGuiClosed due to StackOverflow
    public void onClose() {
        this.mc.displayGuiScreen(this.prevScreen);
        super.onGuiClosed();
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();

        if (this.maxScroll > 0) {
            int wheel = Mouse.getEventDWheel();
            if (wheel != 0) {
                int next = MathHelper.clamp(this.scrollOffset - Integer.signum(wheel) * 18, 0, this.maxScroll);
                if (next != this.scrollOffset) {
                    this.scrollOffset = next;
                    this.rebuildGUI();
                }
            }
        }
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        super.mouseClicked(mouseX, mouseY, mouseButton);

        for (Element element : this.children) {
            if (element.mouseClicked(mouseX, mouseY, mouseButton)) {
                break;
            }
        }
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int clickedMouseButton, long timeSinceLastClick) {
        super.mouseClickMove(mouseX, mouseY, clickedMouseButton, timeSinceLastClick);

        if (clickedMouseButton == 0) {
            for (Element element : this.children) {
                if (element.mouseDragged(mouseX, mouseY)) {
                    break;
                }
            }
        }
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        super.mouseReleased(mouseX, mouseY, state);

        for (Element element : this.children) {
            element.mouseReleased(mouseX, mouseY, state);
        }
    }
}
