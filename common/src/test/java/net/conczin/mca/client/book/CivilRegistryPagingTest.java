package net.conczin.mca.client.book;

import net.conczin.mca.network.Network;
import net.conczin.mca.network.c2s.CivilRegistryPageRequest;
import net.conczin.mca.network.s2c.CivilRegistryResponse;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CivilRegistryPagingTest {
    private static final Optional<CivilRegistryResponse.JournalId> VILLAGE =
            Optional.of(new CivilRegistryResponse.JournalId(Level.OVERWORLD.location(), 7));

    @BeforeAll static void init(){SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();}

    @SuppressWarnings("unchecked")
    private static List<String> displayed(net.conczin.mca.client.book.pages.Page page) throws ReflectiveOperationException {
        var field = net.conczin.mca.client.book.pages.ListPage.class.getDeclaredField("text");
        field.setAccessible(true);
        return ((List<Component>)field.get(page)).stream().map(c -> c.getString().stripLeading()).toList();
    }

    @Test void existingVillageWithNoEntriesShowsEmptyJournalNotNoVillage() throws ReflectiveOperationException {
        List<CivilRegistryPageRequest> sent = new ArrayList<>();
        Network.registerClientSender(p -> sent.add((CivilRegistryPageRequest) p));
        try {
            var book = new CivilRegistryBook("journal", Component.literal("author"));
            book.open(); book.getPage(0);
            book.receive(new CivilRegistryResponse(sent.getFirst().index(), 0, VILLAGE, List.of()));
            assertEquals(List.of(Component.translatableWithFallback("civil_registry.no_entries", "No entries yet.").getString()),
                    displayed(book.getPage(0)), "an empty village journal should not say there is no village nearby");
            book.open(); book.getPage(0);
            book.receive(new CivilRegistryResponse(sent.getLast().index(), 0, Optional.empty(), List.of()));
            assertEquals(List.of(Component.translatableWithFallback("civil_registry.empty", "No village nearby.").getString()),
                    displayed(book.getPage(0)));
        } finally { Network.registerClientSender(null); }
    }

    @Test void changedVillageStopsOpenBookWithoutAppendingForeignPage() throws ReflectiveOperationException {
        List<CivilRegistryPageRequest> sent = new ArrayList<>();
        Network.registerClientSender(p -> sent.add((CivilRegistryPageRequest) p));
        try {
            var book = new CivilRegistryBook("journal", Component.literal("author")) {
                protected List<Component> wrapEntry(Component line) { return List.of(line); }
            };
            book.open(); book.getPage(0);
            book.receive(new CivilRegistryResponse(sent.getFirst().index(), 2, VILLAGE, List.of(Component.literal("original"))));
            book.getPage(1);
            var other = Optional.of(new CivilRegistryResponse.JournalId(Level.OVERWORLD.location(), 8));
            book.receive(new CivilRegistryResponse(sent.getLast().index(), 2, other, List.of(Component.literal("different village"))));
            assertEquals(List.of("original"), displayed(book.getPage(0)));
            assertEquals(List.of(Component.translatableWithFallback("civil_registry.unavailable", "This journal is no longer available.").getString()),
                    displayed(book.getPage(1)));
            assertEquals(2, book.getPageCount());
            book.getPage(2);
            assertEquals(2, sent.size());
        } finally { Network.registerClientSender(null); }
    }

    @Test void delayedReplyAndLongEntryNeverRepeatOrSkipTheCursor() throws ReflectiveOperationException {
        List<CivilRegistryPageRequest> sent=new ArrayList<>();
        Network.registerClientSender(p -> sent.add((CivilRegistryPageRequest)p));
        try {
            var book=new CivilRegistryBook("journal",Component.literal("author")){
                protected List<Component> wrapEntry(Component line){
                    return line.getString().equals("long") ? java.util.stream.IntStream.range(0,17)
                            .mapToObj(i -> (Component)Component.literal("line "+i)).toList() : List.of(line);
                }
            };
            book.open();book.getPage(0);book.getPage(1);
            assertEquals(1,sent.size(),"a second request reused the cursor while the first reply was in flight");
            var first=sent.getFirst();
            var batch=new ArrayList<Component>();batch.add(Component.literal("long"));
            for(int i=1;i<14;i++) batch.add(Component.literal("entry "+i));
            book.receive(new CivilRegistryResponse(first.index(),15,VILLAGE,batch));
            // 30 display lines are three reader pages, but only fourteen source entries.
            var displayed = new ArrayList<String>();
            for (int i=0;i<3;i++) displayed.addAll(displayed(book.getPage(i)));
            var expected = new ArrayList<String>();
            for (int i=0;i<17;i++) expected.add("line "+i);
            for (int i=1;i<14;i++) expected.add("entry "+i);
            assertEquals(expected,displayed,"a wrapped line or following entry was lost, duplicated, or reordered");
            assertEquals(1,sent.size(),"wrapping an entry requested its source twice");
            book.getPage(3);
            assertEquals(2,sent.size());
            assertEquals(14,sent.getLast().from(),"the cursor must count source entries, not wrapped lines");
            assertEquals(VILLAGE, sent.getLast().journal());
            book.receive(new CivilRegistryResponse(first.index(),15,VILLAGE,batch));
            book.receive(new CivilRegistryResponse(sent.getLast().index(),15,VILLAGE,List.of(Component.literal("end"))));
            assertEquals(4,book.getPageCount(),"a duplicate response appended duplicate pages");
        } finally {Network.registerClientSender(null);}
    }
}
