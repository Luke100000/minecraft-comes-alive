package net.conczin.mca.datafix.fixes;

import com.mojang.datafixers.DSL;
import com.mojang.datafixers.DataFix;
import com.mojang.datafixers.TypeRewriteRule;
import com.mojang.datafixers.schemas.Schema;
import com.mojang.serialization.Dynamic;
import net.conczin.mca.datafix.McaDataFixers;

public final class SharedHairFix extends DataFix {
    public SharedHairFix(Schema schema) {
        super(schema, false);
    }

    @Override
    protected TypeRewriteRule makeRule() {
        return fixTypeEverywhereTyped("MCA: merge duplicate hairstyles",
                getInputSchema().getType(McaDataFixers.MCA_DATA),
                typed -> typed.update(DSL.remainderFinder(), root -> root
                        .update("Hair", SharedHairFix::migrate)
                        .update("HairStyle", SharedHairFix::migrate)
                        .update("HairBase", SharedHairFix::migrate)));
    }

    private static <T> Dynamic<T> migrate(Dynamic<T> value) {
        String id = value.asString("");
        String replacement = migrateId(id);
        return replacement.equals(id) ? value : value.createString(replacement);
    }

    public static String migrateId(String id) {
        return switch (id) {
            case "mca:skins/hair/male/5.png", "mca:skins/hair/female/7.png" -> "mca:skins/hair/neutral/7.png";
            case "mca:skins/hair/male/19.png", "mca:skins/hair/female/19.png" -> "mca:skins/hair/neutral/19.png";
            default -> id;
        };
    }
}
