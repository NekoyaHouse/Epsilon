package com.github.epsilon.modules.impl.render.deltaforce;

import org.junit.Assume;
import org.junit.Test;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class KnifeLiveAssetTest {

    @Test(timeout = 600_000)
    public void allPublishedKnifeDataParsesAndSkins() throws Exception {
        Assume.assumeTrue(
            "Set EPSILON_KNIFE_LIVE_TEST=1 to download and validate all published knife packs",
            "1".equals(System.getenv("EPSILON_KNIFE_LIVE_TEST"))
        );

        Path cache = Path.of("build", "knife-live-test-cache").toAbsolutePath();
        Files.createDirectories(cache);
        URI base = URI.create(
            KnifeAssetStore.DEFAULT_BASE_URL.trim() + "/api/v1/knife-assets/"
        );
        int models = 0;
        int clips = 0;
        try (KnifeAssetStore store = new KnifeAssetStore(cache, base)) {
            for (KnifeType type : KnifeType.values()) {
                Path directory = store.request(type).get(300, TimeUnit.SECONDS);
                ValidationResult result = validate(new KnifeData(directory, type.id, true));
                models += result.models();
                clips += result.clips();
                if (type == KnifeType.Annihil) {
                    result = validate(new KnifeData(directory, type.id, false));
                    models += result.models();
                    clips += result.clips();
                }
            }
        }
        assertTrue("At least nineteen first-person and world models were parsed", models >= 38);
        assertTrue("Animation tracks were parsed", clips > 0);
    }

    private record ValidationResult(int models, int clips) {
    }

    private static ValidationResult validate(KnifeData data) {
        validateModel(data.firstPerson, data.animations);
        validateModel(data.world, data.worldAnimations);
        int models = 2;
        int clips = data.animations.size() + data.hands.size() + data.cameras.size();
        for (KnifeData.Prop prop : data.props) {
            validateModel(prop.model(), prop.animations());
            models++;
        }
        for (var track : data.hands.values()) {
            assertTrue("Hand tracks contain five bones", track.bones == 5);
            for (int bone = 0; bone < 5; bone++) {
                assertTrue(
                    "Hand pose is finite",
                    track.sample(track.duration() * .37, bone, false).matrix().isFinite()
                );
            }
        }
        for (var entry : data.hands.entrySet()) {
            for (double fraction : new double[]{0, .37, .8, .99}) {
                var track = entry.getValue();
                double time = track.duration() * fraction;
                KnifeData.Pose[] hands = new KnifeData.Pose[5];
                for (int bone = 0; bone < hands.length; bone++) {
                    hands[bone] = track.sample(time, bone, false);
                }
                var rig = KnifeHandRig.sample(data, hands, entry.getKey(), time, 1.15f);
                assertTrue("Corrected hand rig is finite", rig.weapon().isFinite()
                    && rig.rightWrist().isFinite()
                    && rig.leftWrist().isFinite()
                    && rig.rightForearm().isFinite()
                    && rig.leftForearm().isFinite());
            }
        }
        for (var mesh : data.firstPerson.meshes()) {
            assertNotNull("First-person material has a texture", data.texture(mesh.material()));
        }
        assertFalse("Clip manifest is not empty", data.hands.isEmpty());
        return new ValidationResult(models, clips);
    }

    private static void validateModel(
        KnifeData.Model model,
        java.util.Map<String, KnifeData.Track> tracks
    ) {
        assertFalse("Model contains meshes", model.meshes().isEmpty());
        for (var track : tracks.values()) {
            assertTrue("Animation matches skeleton", track.bones == model.bones().length);
            for (var matrix : model.skin(track, track.duration() * .37, false)) {
                assertTrue("Skin matrix is finite", matrix.isFinite());
            }
        }
        for (var matrix : model.skin(null, 0, false)) {
            assertTrue("Bind skin matrix is finite", matrix.isFinite());
        }
    }
}
