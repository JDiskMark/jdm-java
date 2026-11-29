package org.metricus.jdm.model;

import java.io.File;
import java.util.List;

public record BatchConfig(
    List<File> drives,
    List<BenchmarkProfile> profiles,
    int cooldownSeconds
) {
    public static BatchConfig of(List<File> drives, List<BenchmarkProfile> profiles, int cooldownSeconds) {
        return new BatchConfig(List.copyOf(drives), List.copyOf(profiles), cooldownSeconds);
    }

    public int totalRuns() {
        return drives.size() * profiles.size();
    }
}
