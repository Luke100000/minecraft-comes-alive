package net.conczin.mca.client.book;

import net.conczin.mca.client.book.pages.Page;
import net.conczin.mca.client.book.pages.SimpleListPage;
import net.conczin.mca.client.book.pages.TitlePage;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.c2s.CivilRegistryPageRequest;
import net.conczin.mca.network.s2c.CivilRegistryResponse;
import net.conczin.mca.network.s2c.CivilRegistryResponse.JournalId;
import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class CivilRegistryBook extends Book {
    private static final int LINES_PER_PAGE = 14;
    private static int nextRequestId;  // Client-thread sequence: ignore delayed replies from an earlier book.
    private final List<Page> pages = new ArrayList<>();
    private final Page loading = new TitlePage("...", "");
    private Integer pending;
    private Optional<JournalId> journal = Optional.empty();
    private int consumed;
    private int snapshotSize;
    private boolean finished;

    public CivilRegistryBook(String name, Component author) { super(name, author); }

    @Override public void open() {
        super.open(); pages.clear(); pending = null; journal = Optional.empty(); consumed = 0; snapshotSize = -1; finished = false;
    }

    @Override public int getPageCount() { return Math.max(1, pages.size() + (finished ? 0 : 1)); }
    @Override public boolean showPageCount() { return false; }

    @Override public Page getPage(int index) {
        if (index >= 0 && index < pages.size()) return pages.get(index);
        if (index == pages.size() && !finished && pending == null) {
            if (!Network.canSendToServer(CivilRegistryPageRequest.TYPE)) {
                finished = true;
                var unavailable = new SimpleListPage(List.of(Component.translatableWithFallback("gui.mca.matchServerVersion",
                        "This feature needs matching MCA versions on client and server.")));
                pages.add(unavailable);
                return unavailable;
            }
            pending = ++nextRequestId;
            Network.sendToServer(new CivilRegistryPageRequest(pending, consumed, snapshotSize, journal));
        }
        return loading;
    }

    protected List<Component> wrapEntry(Component entry) { return FlowingText.wrap(entry, 110); }

    public void receive(CivilRegistryResponse page) {
        if (pending == null || pending != page.index()) return;
        pending = null;
        if (page.journal().isEmpty() || (journal.isPresent() && !journal.equals(page.journal()))) {
            finished = true;
            Component notice = journal.isPresent()
                    ? Component.translatableWithFallback("civil_registry.unavailable", "This journal is no longer available.")
                    : Component.translatableWithFallback("civil_registry.empty", "No village nearby.");
            pages.add(new SimpleListPage(List.of(notice)));
            return;
        }
        journal = page.journal();
        snapshotSize = page.snapshotSize();
        List<Component> entries = page.lines();
        consumed += entries.size();
        finished = entries.isEmpty() || consumed >= snapshotSize;

        var lines = new ArrayList<Component>(LINES_PER_PAGE);
        for (Component entry : entries) {
            boolean first = true;
            for (Component line : wrapEntry(entry)) {
                lines.add(first ? line : Component.literal(" ").append(line));
                first = false;
                if (lines.size() == LINES_PER_PAGE) {
                    pages.add(new SimpleListPage(List.copyOf(lines)));
                    lines.clear();
                }
            }
        }
        if (!lines.isEmpty()) pages.add(new SimpleListPage(List.copyOf(lines)));
        if (finished && pages.isEmpty()) pages.add(new SimpleListPage(List.of(Component.translatableWithFallback("civil_registry.no_entries", "No entries yet."))));
    }
}
