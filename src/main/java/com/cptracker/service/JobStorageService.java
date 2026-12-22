package com.cptracker.service;

import com.cptracker.config.TrackerProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Manages isolated temporary folders per upload and cleans up expired folders automatically.
 */
@Service
public class JobStorageService {

    private static final Pattern VALID_JOB_ID = Pattern.compile("^[0-9a-f]{32}$");

    private final Path baseTempDir;
    private final int jobTtlMinutes;

    public JobStorageService(TrackerProperties properties) {
        this.baseTempDir = Path.of(properties.getTempDir()).toAbsolutePath().normalize();
        this.jobTtlMinutes = properties.getJobTtlMinutes();
    }

    /**
     * Creates a new unique directory for one user's upload job.
     */
    public JobWorkspace createJobWorkspace() throws IOException {
        Files.createDirectories(baseTempDir);
        String jobId = UUID.randomUUID().toString().replace("-", "");
        Path jobDir = baseTempDir.resolve(jobId);
        Files.createDirectories(jobDir);
        return new JobWorkspace(jobId, jobDir, jobDir.resolve("input.xlsx"));
    }

    /**
     * Returns the job directory if the ID format is valid and the directory exists.
     */
    public Path getJobDir(String jobId) {
        if (jobId == null || !VALID_JOB_ID.matcher(jobId).matches()) {
            return null;
        }
        Path jobDir = baseTempDir.resolve(jobId).normalize();
        if (!jobDir.startsWith(baseTempDir) || !Files.isDirectory(jobDir)) {
            return null;
        }
        return jobDir;
    }

    /**
     * Returns the uploaded input.xlsx path for an existing job, or null if expired/missing.
     */
    public Path getInputFile(String jobId) {
        Path jobDir = getJobDir(jobId);
        if (jobDir == null) {
            return null;
        }
        Path inputFile = jobDir.resolve("input.xlsx");
        return Files.isRegularFile(inputFile) ? inputFile : null;
    }

    /**
     * Updates the job directory timestamp so active long-running fetches do not expire mid-run.
     */
    public void touchJob(String jobId) {
        Path jobDir = getJobDir(jobId);
        if (jobDir == null) {
            return;
        }
        try {
            Files.setLastModifiedTime(jobDir, FileTime.from(Instant.now()));
        } catch (IOException ignored) {
            // Best-effort refresh.
        }
    }

    /**
     * Immediately deletes a job's temporary folder and all files inside it.
     */
    public void deleteJob(String jobId) {
        Path jobDir = getJobDir(jobId);
        if (jobDir == null) {
            return;
        }
        deleteRecursively(jobDir);
    }

    /**
     * Returns the count of currently stored temporary job folders without exposing any job IDs or student data.
     */
    public int countActiveJobs() {
        if (!Files.isDirectory(baseTempDir)) {
            return 0;
        }
        try (Stream<Path> entries = Files.list(baseTempDir)) {
            return (int) entries
                    .filter(Files::isDirectory)
                    .filter(path -> VALID_JOB_ID.matcher(path.getFileName().toString()).matches())
                    .count();
        } catch (IOException ignored) {
            return 0;
        }
    }

    public int getJobTtlMinutes() {
        return jobTtlMinutes;
    }

    /**
     * Runs every 5 minutes to delete abandoned upload folders older than the TTL.
     */
    @Scheduled(fixedDelay = 300_000)
    public void cleanupExpiredJobs() {
        if (!Files.isDirectory(baseTempDir)) {
            return;
        }
        Instant cutoff = Instant.now().minus(jobTtlMinutes, ChronoUnit.MINUTES);
        try (Stream<Path> entries = Files.list(baseTempDir)) {
            entries.filter(Files::isDirectory)
                    .filter(path -> VALID_JOB_ID.matcher(path.getFileName().toString()).matches())
                    .forEach(path -> {
                        try {
                            Instant modified = Files.getLastModifiedTime(path).toInstant();
                            if (modified.isBefore(cutoff)) {
                                deleteRecursively(path);
                            }
                        } catch (IOException ignored) {
                            // Skip inaccessible folders and try again on the next sweep.
                        }
                    });
        } catch (IOException ignored) {
            // Base temp folder may not exist yet or may be busy.
        }
    }

    private void deleteRecursively(Path target) {
        try (Stream<Path> walk = Files.walk(target)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best-effort cleanup on Windows if a stream is still closing.
                }
            });
        } catch (IOException ignored) {
            // Best-effort cleanup.
        }
    }

    public record JobWorkspace(String jobId, Path jobDir, Path inputFile) {
    }
}
