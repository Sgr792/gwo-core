package com.sgr792.gwo.modular;

import com.sgr792.gwo.content.GunDefinition;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.TreeMap;

/** Stable content fingerprint, cached by immutable definition identity rather than per frame hashing. */
public final class GunPropertyRevision {
    public static final String KEY = "gwo_property_content";
    private static final Map<GunDefinition, String> CACHE = new IdentityHashMap<>();
    private GunPropertyRevision() {}
    public static synchronized String of(GunDefinition definition) {
        String cached = CACHE.get(definition);
        if (cached != null) return cached;
        var base = GunProperties.fromDefinition(definition).toTag();
        StringBuilder text = new StringBuilder();
        base.keySet().stream().sorted().forEach(k -> text.append(k).append('=').append(base.get(k)).append(';'));
        var ballistics = definition.ballistics();
        text.append('|').append(definition.range()).append('|').append(ballistics.muzzleVelocity())
                .append('|').append(ballistics.gravity()).append('|').append(ballistics.drag())
                .append('|').append(ballistics.waterDrag()).append('|').append(ballistics.lifeSeconds())
                .append('|').append(ballistics.headshotMultiplier()).append('|').append(ballistics.hitboxInflation());
        new TreeMap<>(definition.moduleTree().modules()).forEach((id, module) -> {
            text.append('|').append(id).append(':').append(module.defaultInstalled())
                    .append(':').append(module.slot()).append(':').append(module.type())
                    .append(':').append(new TreeMap<>(module.properties().set()))
                    .append(':').append(new TreeMap<>(module.properties().add()))
                    .append(':').append(new TreeMap<>(module.properties().multiply()));
        });
        try {
            String result = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.toString().getBytes(StandardCharsets.UTF_8)));
            if (CACHE.size() >= 256) CACHE.clear();
            CACHE.put(definition, result);
            return result;
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
