package org.metricus.jdm.model;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * A named set of {@link BenchmarkProfile}s that can be run together as a batch (#299).
 * Lives in the model so the GUI, and later the CLI and batch records, share one definition.
 */
public enum BenchmarkSuite {

    // Hand-picked selection that matches no named suite; it holds no profiles of its own.
    CUSTOM("Custom",
            "Profiles selected individually"),

    BASELINE("JDM Baseline",
            "Core sequential, random and write stress profiles for comparing drives",
            BenchmarkProfile.QUICK_TEST,
            BenchmarkProfile.MAX_THROUGHPUT,
            BenchmarkProfile.HIGH_LOAD_RANDOM_T32,
            BenchmarkProfile.LOW_LOAD_RANDOM_T1,
            BenchmarkProfile.MAX_WRITE_STRESS),

    CONTENT_CREATOR("Content Creator",
            "Media playback, video export and photo library workloads",
            BenchmarkProfile.MEDIA_PLAYBACK,
            BenchmarkProfile.VIDEO_EXPORTING,
            BenchmarkProfile.PHOTO_LIBRARY),

    // USB suites (#323) skip the large sustained-write profiles, which can exceed
    // stick capacity and wear cheap flash, and T32, which most sticks cannot queue.
    FLASH_DRIVE("Flash Drive",
            "USB 2.0 and basic flash sticks: copy speed and small-file performance (needs ~2 GB free)",
            BenchmarkProfile.QUICK_TEST,
            BenchmarkProfile.LOW_LOAD_RANDOM_T1),

    // Media Playback writes ~20 GB during read prep, so it is kept off Flash Drive.
    PORTABLE_SSD("Portable SSD",
            "Fast USB 3.x and USB-C SSDs: adds media and photo library reads (needs ~25 GB free)",
            BenchmarkProfile.QUICK_TEST,
            BenchmarkProfile.LOW_LOAD_RANDOM_T1,
            BenchmarkProfile.MEDIA_PLAYBACK,
            BenchmarkProfile.PHOTO_LIBRARY),

    HOUSE_PARTY_PROTOCOL("House Party Protocol",
            "Runs every profile",
            BenchmarkProfile.getDefaults());

    private final String name;
    private final String description;
    private final List<BenchmarkProfile> profiles;

    BenchmarkSuite(String name, String description, BenchmarkProfile... profiles) {
        this.name = name;
        this.description = description;
        this.profiles = List.of(profiles);
    }

    public String getName() { return name; }
    public String getDescription() { return description; }

    /** Profiles in this suite, in the default profile order. Empty for {@link #CUSTOM}. */
    public List<BenchmarkProfile> getProfiles() { return profiles; }

    @Override
    public String toString() { return name; }

    /**
     * The named suite whose profiles exactly match the selection, or {@link #CUSTOM}.
     * Order does not matter; an empty selection is CUSTOM.
     */
    public static BenchmarkSuite match(Iterable<BenchmarkProfile> selected) {
        Set<BenchmarkProfile> selection = EnumSet.noneOf(BenchmarkProfile.class);
        selected.forEach(selection::add);
        if (selection.isEmpty()) return CUSTOM;
        return Arrays.stream(values())
                .filter(s -> s != CUSTOM && EnumSet.copyOf(s.profiles).equals(selection))
                .findFirst()
                .orElse(CUSTOM);
    }
}
