package com.codeagent.mcp.workspace;

import com.codeagent.mcp.codegraph.CodeGraph;

import java.nio.file.Path;
import java.time.OffsetDateTime;

/**
 * 분석하려고 불러온 저장소와 그 코드 그래프.
 *
 * @param id      도구에서 저장소를 가리키는 이름 (예: vulnerable-app)
 * @param root    클론·로컬 루트 (Git HEAD·라이브러리 검사는 여기 기준)
 * @param subPath 모노레포에서 분석할 하위 폴더(루트 기준 상대경로). 전체면 null
 * @param gitUrl  로컬 폴더에서 불러왔으면 null
 */
public record LoadedRepository(String id, Path root, String subPath, String gitUrl, String branch, String commitSha,
                               CodeGraph graph, OffsetDateTime loadedAt) {

    /** 코드 그래프·파일 읽기가 보는 실제 뿌리. subPath 가 있으면 그 하위트리 */
    public Path analyzedRoot() {
        return subPath == null ? root : root.resolve(subPath).normalize();
    }

    public String origin() {
        String suffix = subPath == null ? "" : " [" + subPath + "]";
        if (gitUrl == null) {
            return (commitSha == null ? root.toString() : root + " @ " + commitSha.substring(0, Math.min(12, commitSha.length()))) + suffix;
        }
        return gitUrl + " (" + branch + " @ " + commitSha.substring(0, Math.min(12, commitSha.length())) + ")" + suffix;
    }
}
