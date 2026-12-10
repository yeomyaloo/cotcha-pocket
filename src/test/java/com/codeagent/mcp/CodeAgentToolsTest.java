package com.codeagent.mcp;

import com.codeagent.mcp.dependency.OsvClient;
import com.codeagent.mcp.findings.FindingStore;
import com.codeagent.mcp.tools.Args;
import com.codeagent.mcp.tools.CodeAgentTools;
import com.codeagent.mcp.tools.ToolDef;
import com.codeagent.mcp.tools.ToolException;
import com.codeagent.mcp.workspace.RepositoryRegistry;
import com.codeagent.mcp.workspace.Workspace;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CodeAgentToolsTest {

    static final Path FIXTURE = Path.of("src/test/resources/fixtures/vulnerable-app").toAbsolutePath();

    @TempDir
    Path home;

    private Workspace workspace;
    private CodeAgentTools tools;

    @BeforeEach
    void setUp() {
        workspace = new Workspace(home, List.of("github.com"), 50L * 1024 * 1024, 30);
        tools = new CodeAgentTools(workspace, new RepositoryRegistry(workspace), new FindingStore(workspace.findings()));
        call("load_repository", Map.of("path", FIXTURE.toString()));
    }

    @Test
    void 저장소를_불러오면_코드_그래프_통계를_돌려준다() {
        String result = call("load_repository", Map.of("path", FIXTURE.toString(), "name", "Vuln App"));

        assertThat(result).contains("저장소 id: vuln-app", "진입점 5", "위험 지점 7", "경로(쌍) 6개");
    }

    @Test
    void sub_path_를_주면_그_하위트리만_읽고_검색한다() throws Exception {
        Path repo = home.resolve("mono");
        Files.createDirectories(repo.resolve("services/api"));
        Files.createDirectories(repo.resolve("services/web"));
        Files.writeString(repo.resolve("services/api/Api.java"), "class Api { String marker = \"API_HERE\"; }\n");
        Files.writeString(repo.resolve("services/web/Web.java"), "class Web { String marker = \"WEB_HERE\"; }\n");

        String loaded = call("load_repository", Map.of("path", repo.toString(), "name", "mono", "sub_path", "services/api"));
        assertThat(loaded).contains("[services/api]");

        // 하위트리 뿌리 기준 경로로 읽힌다
        assertThat(call("read_file", Map.of("repo", "mono", "path", "Api.java"))).contains("API_HERE");
        // 하위트리 밖(web)은 검색에 잡히지 않는다
        assertThat(call("grep_code", Map.of("repo", "mono", "pattern", "WEB_HERE", "file_glob", "**.java")))
                .doesNotContain("WEB_HERE");
    }

    @Test
    void sub_path_가_저장소_밖을_가리키면_막는다() {
        assertThatThrownBy(() -> call("load_repository", Map.of("path", FIXTURE.toString(), "name", "x", "sub_path", "../..")))
                .hasMessageContaining("저장소 밖");
    }

    @Test
    void 없는_sub_path_면_막는다() {
        assertThatThrownBy(() -> call("load_repository", Map.of("path", FIXTURE.toString(), "name", "x", "sub_path", "does/not/exist")))
                .hasMessageContaining("subPath 폴더가 없음");
    }

    @Test
    void 파이썬_FastAPI_저장소도_같은_형식으로_분석한다() {
        Path app = Path.of("src/test/resources/fixtures/fastapi-app").toAbsolutePath();
        String loaded = call("load_repository", Map.of("path", app.toString()));
        assertThat(loaded).contains("언어: python", "진입점 12", "위험 지점 12");

        String entries = call("list_entry_points", Map.of("repo", "fastapi-app"));
        assertThat(entries).contains("POST /api/scan/nmap · scan.run_nmap · app/routers/scan.py:18 · Depends: deps.get_current_user");
        assertThat(entries).contains("GET /about · files.about · app/routers/files.py:22 · Depends 없음");

        String paths = call("list_sink_paths", Map.of("repo", "fastapi-app"));
        assertThat(paths).contains("POST /api/scan/nmap  →  [COMMAND CWE-78] asyncio.create_subprocess_exec");
        assertThat(paths).containsPattern("scan\\.run_nmap\\(#\\d+\\) › scanner\\.run_nmap\\(#\\d+\\)");

        String sinks = call("list_sinks", Map.of("repo", "fastapi-app", "category", "ssrf"));
        assertThat(sinks).contains("[SSRF CWE-918] httpx.Client.get · scan.fetch · app/routers/scan.py:");

        String callers = call("get_callers", Map.of("repo", "fastapi-app", "node", "scanner.run_nmap"));
        assertThat(callers).contains("app.routers.scan.run_nmap");

        String grep = call("grep_code", Map.of("repo", "fastapi-app", "pattern", "shell=True"));
        // 저장소 언어가 python 이면 기본 대상은 **.py (Java 기본값 **.java 였으면 아무것도 안 나옴)
        assertThat(grep).contains("app/routers/scan.py:");
    }

    @Test
    void 인터페이스를_거쳐_SQL_위험_지점까지_가는_경로를_찾는다() {
        String result = call("list_sink_paths", Map.of("repo", "vulnerable-app"));

        assertThat(result).contains("GET /api/users/search  →  [SQL CWE-89] org.springframework.jdbc.core.JdbcTemplate.queryForList");
        assertThat(result).containsPattern("UserService#search\\(String\\)\\(#\\d+\\) › UserServiceImpl#search\\(String\\)");
        assertThat(result).contains("POST /api/users/ping  →  [COMMAND CWE-78]");
        assertThat(result).doesNotContain("/api/users/health");
    }

    @Test
    void 호출하는_쪽을_이름이나_번호로_찾는다() {
        String callers = call("get_callers", Map.of("repo", "vulnerable-app", "node", "UserServiceImpl#findByName"));
        assertThat(callers).contains("UserServiceImpl#search(String)");

        String found = call("find_code_nodes", Map.of("repo", "vulnerable-app", "query", "CommandService#ping", "kind", "METHOD"));
        String id = found.substring(1, found.indexOf(' '));
        String callees = call("get_callees", Map.of("repo", "vulnerable-app", "node", id));
        assertThat(callees).contains("[COMMAND CWE-78] java.lang.Runtime.exec");
    }

    @Test
    void 저장소의_id_접근을_IDOR_후보로_잡고_주인_조건_쿼리는_제외한다() {
        Path idorApp = Path.of("src/test/resources/fixtures/idor-app").toAbsolutePath();
        assertThat(call("load_repository", Map.of("path", idorApp.toString()))).contains("위험 지점 8", "경로(쌍) 8개");

        assertThat(call("list_sinks", Map.of("repo", "idor-app", "category", "idor")))
                .contains("[IDOR CWE-639] com.example.idor.post.PostRepository.findById",
                        "[IDOR CWE-639] com.example.idor.post.PostRepository.deleteById",
                        "[IDOR CWE-639] com.example.idor.comment.CommentRepository.deleteById")
                .doesNotContain("findByIdAndWriterId");
        assertThat(call("list_sink_paths", Map.of("repo", "idor-app")))
                .contains("GET /api/posts/{id}  →  [IDOR CWE-639] com.example.idor.post.PostRepository.findById")
                .doesNotContain("/api/posts/mine/{id}");
        // 저장소·매퍼에 선언한 id 조회, 요청 본문 그대로 저장도 후보다. 주인 조건이 같이 있으면 아니다
        assertThat(call("list_sinks", Map.of("repo", "idor-app", "category", "idor")))
                .contains("OrderMapper.selectById", "OrderMapper.deleteOrder", "OrderRepository.findDetail",
                        "OrderRepository.findByBuyerId", "OrderRepository.save")
                .doesNotContain("selectMine", "findMine", "findByAddress");
    }

    @Test
    void XXE_XSS_약한_암호화를_위험_지점으로_잡고_위험한_분류부터_보여준다() {
        call("load_repository", Map.of("path", Path.of("src/test/resources/fixtures/owasp-app").toAbsolutePath().toString()));

        assertThat(call("list_sinks", Map.of("repo", "owasp-app")))
                .contains("XXE CWE-611", "org.dom4j.io.SAXReader.read", "XSS CWE-79", "WEAK_CRYPTO CWE-328", "WEAK_CRYPTO CWE-327", "WEAK_RANDOM CWE-330");
        String paths = call("list_sink_paths", Map.of("repo", "owasp-app"));
        assertThat(paths.indexOf("XXE")).isLessThan(paths.indexOf("XSS"));
        assertThat(paths.indexOf("XSS")).isLessThan(paths.indexOf("WEAK_RANDOM"));
    }

    @Test
    void 프론트엔드_코드의_위험한_패턴을_잡고_비밀값은_가린다() {
        call("load_repository", Map.of("path", Path.of("src/test/resources/fixtures/owasp-app").toAbsolutePath().toString()));

        String sinks = call("list_sinks", Map.of("repo", "owasp-app"));
        assertThat(sinks).contains("[프론트엔드] [XSS CWE-79] React dangerouslySetInnerHTML",
                "[프론트엔드] [TOKEN_STORAGE CWE-922]", "[프론트엔드] [OPEN_REDIRECT CWE-601]", "[프론트엔드] [POSTMESSAGE CWE-346]",
                "[프론트엔드] [CODE_INJECTION CWE-95] eval", "[프론트엔드] [HARDCODED_SECRET CWE-798]", "AKIA****(가림)",
                "frontend/src/legacy.js:2")
                .doesNotContain("IOSFODNN7EXAMPLE", "node_modules", ".test.tsx");
        assertThat(call("list_sink_paths", Map.of("repo", "owasp-app"))).doesNotContain("[프론트엔드]", "dangerouslySetInnerHTML");
    }

    @Test
    void OSV_검사를_끄면_라이브러리_목록만_보여준다() {
        CodeAgentTools offline = new CodeAgentTools(workspace, new RepositoryRegistry(workspace), new FindingStore(workspace.findings()),
                new OsvClient("http://127.0.0.1:9", false, 1));
        run(offline, "load_repository", Map.of("path", Path.of("src/test/resources/fixtures/deps-maven").toAbsolutePath().toString()));

        String result = run(offline, "check_dependencies", Map.of("repo", "deps-maven"));

        assertThat(result).contains("빌드 파일: pom.xml", "라이브러리 4개", "알려진 취약점 검사 못 함", "MCP_CODE_AGENT_OSV=off",
                "이번이 첫 검사");
    }

    @Test
    void 라이브러리_검사를_기록하고_커밋과_함께_지난_검사와_비교한다(@TempDir Path repo) throws Exception {
        String pom = Files.readString(Path.of("src/test/resources/fixtures/deps-maven/pom.xml"));
        Files.writeString(repo.resolve("pom.xml"), pom);
        String first = commit(repo, "첫 커밋");
        CodeAgentTools offline = new CodeAgentTools(workspace, new RepositoryRegistry(workspace), new FindingStore(workspace.findings()),
                new OsvClient("http://127.0.0.1:9", false, 1));
        // 폴더에 .git 이 있으면 HEAD 커밋을 기록한다
        assertThat(run(offline, "load_repository", Map.of("path", repo.toString(), "name", "deps"))).contains("@ " + first.substring(0, 12));
        run(offline, "check_dependencies", Map.of("repo", "deps"));

        Files.writeString(repo.resolve("pom.xml"), pom.replace("<snakeyaml.version>1.29</snakeyaml.version>", "<snakeyaml.version>2.0</snakeyaml.version>"));
        commit(repo, "snakeyaml 올림");
        run(offline, "load_repository", Map.of("path", repo.toString(), "name", "deps"));
        String second = run(offline, "check_dependencies", Map.of("repo", "deps"));

        assertThat(second).contains("커밋 " + first.substring(0, 12) + ")와 비교", "버전 변경 org.yaml:snakeyaml 1.29 → 2.0");
        assertThat(Files.list(workspace.dependencyScans()).toList()).hasSize(1);
    }

    @Test
    void 발견에_커밋을_남기고_다른_커밋에서_다시_불러오면_알린다(@TempDir Path repo) throws Exception {
        Files.createDirectories(repo.resolve("src"));
        Files.writeString(repo.resolve("src/A.java"), "class A {}\n");
        String first = commit(repo, "첫 커밋");
        call("load_repository", Map.of("path", repo.toString(), "name", "committed"));
        call("record_finding", Map.of("repo", "committed", "title", "테스트 발견", "cwe", "CWE-89", "severity", "high",
                "confidence", "high", "description", "설명", "evidence", List.of(Map.of("file", "src/A.java", "line", 1, "note", "여기"))));
        assertThat(call("export_report", Map.of("repo", "committed"))).contains("기록한 커밋: `" + first.substring(0, 12) + "`");

        Files.writeString(repo.resolve("src/A.java"), "class A { int x; }\n");
        commit(repo, "바꿈");

        assertThat(call("load_repository", Map.of("path", repo.toString(), "name", "committed")))
                .contains("그중 1개는 다른 커밋에서 기록함");
    }

    private static String commit(Path repo, String message) throws Exception {
        try (Git git = Files.isDirectory(repo.resolve(".git")) ? Git.open(repo.toFile()) : Git.init().setDirectory(repo.toFile()).call()) {
            git.add().addFilepattern(".").call();
            return git.commit().setMessage(message).setAuthor("test", "test@example.com").setCommitter("test", "test@example.com")
                    .setSign(false).call().getName();
        }
    }

    @Test
    void 파일을_줄_번호와_함께_읽고_저장소_밖은_막는다() {
        String file = call("read_file", Map.of("repo", "vulnerable-app",
                "path", "src/main/java/com/example/vuln/service/UserServiceImpl.java", "start_line", 24, "end_line", 25));
        assertThat(file).contains("(24-25 / 전체 27줄)", "24 |         String sql = \"select * from users where name = '\" + name + \"'\";");

        assertThatThrownBy(() -> call("read_file", Map.of("repo", "vulnerable-app", "path", "../../../build.gradle")))
                .isInstanceOf(ToolException.class).hasMessageContaining("저장소 밖");
    }

    @Test
    void 코드를_정규식으로_검색한다() {
        assertThat(call("grep_code", Map.of("repo", "vulnerable-app", "pattern", "queryForList")))
                .contains("src/main/java/com/example/vuln/service/UserServiceImpl.java:25:");
        assertThat(call("grep_code", Map.of("repo", "vulnerable-app", "pattern", "@Valid"))).isEqualTo("일치하는 줄 없음");
    }

    @Test
    void 발견을_기록하고_판정하고_보고서로_내보낸다() throws Exception {
        String recorded = call("record_finding", Map.of(
                "repo", "vulnerable-app",
                "title", "사용자 검색 API의 SQL 인젝션",
                "cwe", "cwe-89",
                "severity", "high",
                "confidence", "high",
                "description", "name 이 SQL 문자열에 이어 붙여진다",
                "exploit_scenario", "GET /api/users/search?name=' OR '1'='1",
                "evidence", List.of(Map.of("file", "src/main/java/com/example/vuln/service/UserServiceImpl.java", "line", 24, "note", "문자열 결합")),
                "entry_point", "GET /api/users/search"));
        assertThat(recorded).startsWith("발견 F1 기록함");
        call("record_finding", Map.of("repo", "vulnerable-app", "title", "헬스 체크 정보 노출", "cwe", "CWE-200",
                "severity", "low", "confidence", "low", "description", "상수만 반환",
                "evidence", List.of(Map.of("file", "src/main/java/com/example/vuln/web/UserController.java", "line", 46, "note", "ok"))));

        // 코드 위치가 없거나 발견 설명을 되풀이한 판정 근거는 받지 않는다
        assertThatThrownBy(() -> call("submit_verdict", Map.of("repo", "vulnerable-app", "finding_id", "F1", "verdict", "confirmed",
                "reasoning", "검증 없음"))).hasMessageContaining("파일:줄");
        assertThatThrownBy(() -> call("submit_verdict", Map.of("repo", "vulnerable-app", "finding_id", "F1", "verdict", "confirmed",
                "reasoning", "name 이 SQL 문자열에 이어 붙여진다 (UserServiceImpl.java:24)"))).hasMessageContaining("되풀이");
        assertThat(call("submit_verdict", Map.of("repo", "vulnerable-app", "finding_id", "F1", "verdict", "confirmed",
                "reasoning", "UserController.java:30 에서 요청 파라미터 name 이 그대로 넘어오고 UserServiceImpl.java:24 까지 검증·바인딩이 없다",
                "severity", "critical", "verifier", "independent"))).contains("확정", "심각도 critical", "독립 검증");
        call("submit_verdict", Map.of("repo", "vulnerable-app", "finding_id", "f2", "verdict", "rejected",
                "reasoning", "UserController.java:46 은 고정 문자열 \"ok\" 만 돌려주므로 사용자 정보가 나가지 않는다"));

        assertThat(call("list_findings", Map.of("repo", "vulnerable-app")))
                .isEqualTo("F1 [확정] critical CWE-89 사용자 검색 API의 SQL 인젝션 · GET /api/users/search\n"
                        + "F2 [기각(오탐)] low CWE-200 헬스 체크 정보 노출");

        String markdown = call("export_report", Map.of("repo", "vulnerable-app"));
        assertThat(markdown).contains("확정 1 · 검증 대기 0 · 판단 불가 0 · 기각(오탐) 1", "검증: 독립 검증 1 · 조사한 쪽이 다시 확인 1",
                        "**검증** (독립 검증)", "## F1. 사용자 검색 API의 SQL 인젝션")
                .doesNotContain("## F2.");
        Path saved = Path.of(markdown.substring("저장함: ".length(), markdown.indexOf('\n')));
        assertThat(saved).startsWith(workspace.reports()).exists();

        String sarif = call("export_report", Map.of("repo", "vulnerable-app", "format", "sarif"));
        String sarifJson = Files.readString(Path.of(sarif.substring("저장함: ".length()).strip()));
        assertThat(sarifJson).contains("\"version\" : \"2.1.0\"", "\"ruleId\" : \"CWE-89\"", "\"level\" : \"error\"")
                .doesNotContain("CWE-200");
    }

    @Test
    void 발견은_서버를_다시_켜도_남는다() {
        call("record_finding", Map.of("repo", "vulnerable-app", "title", "명령 인자 주입", "cwe", "CWE-78",
                "severity", "medium", "confidence", "medium", "description", "host 를 이어 붙임",
                "evidence", List.of(Map.of("file", "src/main/java/com/example/vuln/service/CommandService.java", "line", 11, "note", "exec"))));

        CodeAgentTools restarted = new CodeAgentTools(workspace, new RepositoryRegistry(workspace), new FindingStore(workspace.findings()));
        String loaded = run(restarted, "load_repository", Map.of("path", FIXTURE.toString()));

        assertThat(loaded).contains("이전에 기록한 발견 1개");
        assertThat(run(restarted, "list_findings", Map.of("repo", "vulnerable-app"))).contains("F1 [검증 대기] medium CWE-78 명령 인자 주입");
    }

    @Test
    void 잘못된_입력은_고칠_수_있게_알려준다() {
        assertThatThrownBy(() -> call("list_sink_paths", Map.of("repo", "없는-저장소")))
                .hasMessageContaining("load_repository 를 먼저 호출할 것");
        assertThatThrownBy(() -> call("record_finding", Map.of("repo", "vulnerable-app", "title", "t", "cwe", "CWE-1",
                "severity", "urgent", "confidence", "high", "description", "d",
                "evidence", List.of(Map.of("file", "a.java", "line", 1, "note", "n")))))
                .hasMessageContaining("severity");
        assertThatThrownBy(() -> call("record_finding", Map.of("repo", "vulnerable-app", "title", "t", "cwe", "CWE-1",
                "severity", "low", "confidence", "high", "description", "d", "evidence", List.of())))
                .hasMessageContaining("evidence");
        assertThatThrownBy(() -> call("submit_verdict", Map.of("repo", "vulnerable-app", "finding_id", "F9",
                "verdict", "confirmed", "reasoning", "r")))
                .hasMessageContaining("발견 없음: F9");
        assertThatThrownBy(() -> call("load_repository", Map.of()))
                .hasMessageContaining("path 와 git_url 중 하나만");
    }

    @Test
    void 허용하지_않는_Git_주소는_클론하지_않는다() {
        assertThatThrownBy(() -> call("load_repository", Map.of("git_url", "http://github.com/owner/repo.git")))
                .hasMessageContaining("https 주소만");
        assertThatThrownBy(() -> call("load_repository", Map.of("git_url", "https://internal.example.com/owner/repo.git")))
                .hasMessageContaining("허용하지 않는 호스트");
    }

    private String call(String tool, Map<String, Object> args) {
        return run(tools, tool, args);
    }

    private static String run(CodeAgentTools tools, String tool, Map<String, Object> args) {
        ToolDef def = tools.all().stream().filter(t -> t.name().equals(tool)).findFirst().orElseThrow();
        return def.handler().apply(new Args(args));
    }
}
