package kr.co.trito.agent.tool;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Comparator;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Component
public class LocalFileTools {

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            ".txt", ".md", ".log", ".json", ".yml", ".yaml",
            ".xml", ".csv", ".properties", ".java", ".ts", ".js", ".sql", ".gradle"
    );

    private final Path baseDir;
    private final boolean createBackupOnOverwrite;
    private final long maxReadBytes;

    public LocalFileTools(
            @Value("${agent.file-tool.base-dir:./workspace}") String baseDirPath,
            @Value("${agent.file-tool.backup-on-overwrite:true}") boolean createBackupOnOverwrite,
            @Value("${agent.file-tool.max-read-bytes:200000}") long maxReadBytes
    ) throws IOException {
        this.baseDir = Paths.get(baseDirPath).toAbsolutePath().normalize();
        this.createBackupOnOverwrite = createBackupOnOverwrite;
        this.maxReadBytes = maxReadBytes;
        Files.createDirectories(this.baseDir);
        log.info("[FileTool] 작업 루트 디렉터리 초기화 완료: {}", this.baseDir);
    }

    @Tool(description = "현재 파일 도구가 접근하는 허용된 작업 루트 폴더 경로와 정책을 조회합니다.")
    public String getWorkspaceInfo() {
        return String.format("작업 루트 경로: %s | 백업 여부: %s | 허용 확장자: %s",
                baseDir, createBackupOnOverwrite, ALLOWED_EXTENSIONS);
    }

    @Tool(description = "허용된 작업 디렉터리 내의 파일 목록을 조회합니다.")
    public String listFiles(
            @ToolParam(description = "조회할 하위 폴더 상대 경로 (루트면 빈 문자열 또는 '.')") String subPath
    ) {
        try {
            Path targetDir = resolveSafePath((subPath == null || subPath.isBlank()) ? "." : subPath);
            if (!Files.exists(targetDir) || !Files.isDirectory(targetDir)) {
                return "디렉터리가 존재하지 않습니다: " + subPath;
            }

            try (Stream<Path> walk = Files.walk(targetDir, 3)) {
                String list = walk
                        .filter(p -> !p.equals(targetDir))
                        .sorted(Comparator.comparing(Path::toString))
                        .limit(100)
                        .map(p -> {
                            String rel = baseDir.relativize(p).toString().replace('\\', '/');
                            return Files.isDirectory(p) ? "[DIR]  " + rel : "[FILE] " + rel;
                        })
                        .collect(Collectors.joining("\n"));
                return list.isEmpty() ? "(비어 있는 디렉터리)" : list;
            }
        } catch (Exception e) {
            log.warn("[FileTool] listFiles 실패: {}", e.getMessage());
            return "파일 목록 조회 실패: " + e.getMessage();
        }
    }

    @Tool(description = "허용된 작업 디렉터리 내 텍스트/설정/코드 파일의 전체 내용을 읽습니다.")
    public String readFile(
            @ToolParam(description = "읽을 파일의 상대 경로 (예: notes/todo.md)") String relativePath
    ) {
        log.debug("[FileTool] readFile({})", relativePath);
        try {
            Path file = resolveSafeFile(relativePath);
            if (!Files.exists(file) || !Files.isRegularFile(file)) {
                return "파일을 찾을 수 없습니다: " + relativePath;
            }

            long size = Files.size(file);
            if (size > maxReadBytes) {
                return String.format("파일 크기가 제한(%d bytes)을 초과했습니다 (%d bytes).", maxReadBytes, size);
            }

            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("[FileTool] readFile 실패 ({}): {}", relativePath, e.getMessage());
            return "파일 읽기 실패: " + e.getMessage();
        }
    }

    @Tool(description = "파일 내 특정 기존 문자열을 새 문자열로 치환해 부분 수정합니다.")
    public String replaceInFile(
            @ToolParam(description = "수정할 파일의 상대 경로") String relativePath,
            @ToolParam(description = "교체 대상 기존 문자열 (파일 내 실제 내용과 정확히 일치해야 함)") String target,
            @ToolParam(description = "대체할 새 문자열") String replacement
    ) {
        log.debug("[FileTool] replaceInFile({})", relativePath);
        if (target == null || target.isEmpty()) {
            return "치환할 기존 문자열(target)이 비어 있습니다.";
        }
        if (replacement == null) {
            return "대체 문자열(replacement)이 null일 수 없습니다.";
        }

        try {
            Path file = resolveSafeFile(relativePath);
            if (!Files.exists(file) || !Files.isRegularFile(file)) {
                return "파일을 찾을 수 없습니다: " + relativePath;
            }

            String original = Files.readString(file, StandardCharsets.UTF_8);
            if (!original.contains(target)) {
                return "대상 문자열을 파일에서 찾지 못했습니다. readFile로 최신 내용을 먼저 확인하세요.";
            }

            if (createBackupOnOverwrite) {
                Path backupPath = Paths.get(file.toString() + ".bak");
                Files.copy(file, backupPath, StandardCopyOption.REPLACE_EXISTING);
            }

            String updated = original.replace(target, replacement);
            Files.writeString(file, updated, StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING);

            String rel = baseDir.relativize(file).toString().replace('\\', '/');
            return "부분 수정 완료: " + rel + (createBackupOnOverwrite ? " (.bak 백업 생성됨)" : "");
        } catch (Exception e) {
            log.warn("[FileTool] replaceInFile 실패 ({}): {}", relativePath, e.getMessage());
            return "부분 수정 실패: " + e.getMessage();
        }
    }

    @Tool(description = "새 파일을 생성하거나, 부분 치환으로 처리할 수 없는 경우 파일 전체 내용을 기록합니다.")
    public String writeFile(
            @ToolParam(description = "생성 또는 전체 덮어쓰기할 파일의 상대 경로") String relativePath,
            @ToolParam(description = "파일에 기록할 전체 텍스트 내용") String content
    ) {
        log.debug("[FileTool] writeFile({})", relativePath);
        if (content == null) {
            return "저장할 내용이 null일 수 없습니다.";
        }

        try {
            Path file = resolveSafeFile(relativePath);
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }

            boolean existed = Files.exists(file);
            if (existed && createBackupOnOverwrite) {
                Path backupPath = Paths.get(file.toString() + ".bak");
                Files.copy(file, backupPath, StandardCopyOption.REPLACE_EXISTING);
            }

            Files.writeString(
                    file,
                    content,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING
            );

            String rel = baseDir.relativize(file).toString().replace('\\', '/');
            return existed
                    ? "파일 전체 덮어쓰기 완료: " + rel + (createBackupOnOverwrite ? " (.bak 백업 생성됨)" : "")
                    : "새 파일 생성 완료: " + rel;
        } catch (Exception e) {
            log.warn("[FileTool] writeFile 실패 ({}): {}", relativePath, e.getMessage());
            return "파일 저장 실패: " + e.getMessage();
        }
    }

    private Path resolveSafePath(String relative) throws IOException {
        Path resolved = baseDir.resolve(relative).normalize();
        if (!resolved.startsWith(baseDir)) {
            throw new SecurityException("허용된 작업 디렉터리 범위를 벗어난 경로입니다: " + relative);
        }
        if (Files.exists(resolved)) {
            Path real = resolved.toRealPath();
            if (!real.startsWith(baseDir.toRealPath())) {
                throw new SecurityException("심볼릭 링크 우회 경로는 허용되지 않습니다: " + relative);
            }
            return real;
        }
        return resolved;
    }

    private Path resolveSafeFile(String relative) throws IOException {
        if (relative == null || relative.isBlank()) {
            throw new IllegalArgumentException("파일 경로가 비어 있습니다.");
        }
        Path resolved = resolveSafePath(relative);
        String lower = resolved.getFileName().toString().toLowerCase();
        boolean allowedExt = ALLOWED_EXTENSIONS.stream().anyMatch(lower::endsWith);
        if (!allowedExt) {
            throw new SecurityException("허용되지 않은 파일 확장자입니다: " + resolved.getFileName());
        }
        return resolved;
    }
}