package net.conczin.mca.util.network.datasync;

import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class CResourceLocationParameterTest {
    @Test
    void repeatedLookupsReuseParsedResourceLocationInstance() {
        Identifier fallback = Identifier.parse("mca:skins/face/normal/0.png");
        CResourceLocationParameter parameter = CParameter.create("EyeTexture", fallback);
        CompoundTag custom = new CompoundTag();
        custom.putString("EyeTexture", "mca:skins/face/normal/2.png");

        Identifier first = parameter.load(custom, RegistryAccess.EMPTY);
        Identifier second = parameter.load(custom, RegistryAccess.EMPTY);

        assertEquals(Identifier.parse("mca:skins/face/normal/2.png"), first);
        assertSame(first, second);
    }

    @Test
    void defaultAndInvalidValuesReturnDefaultInstance() {
        Identifier fallback = Identifier.parse("mca:skins/face/normal/0.png");
        CResourceLocationParameter parameter = CParameter.create("EyeTexture", fallback);

        CompoundTag defaultTag = new CompoundTag();
        defaultTag.putString("EyeTexture", fallback.toString());
        assertSame(fallback, parameter.load(defaultTag, RegistryAccess.EMPTY));

        CompoundTag invalidTag = new CompoundTag();
        invalidTag.putString("EyeTexture", "NOT A VALID:RESOURCE LOCATION!!");
        assertSame(fallback, parameter.load(invalidTag, RegistryAccess.EMPTY));
    }
}
