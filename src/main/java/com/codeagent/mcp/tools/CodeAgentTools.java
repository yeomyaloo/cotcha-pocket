package com.codeagent.mcp.tools;

import com.codeagent.mcp.codegraph.CodeGraph;
import com.codeagent.mcp.codegraph.CodeGraph.Node;
import com.codeagent.mcp.codegraph.CodeGraph.SinkPath;
import com.codeagent.core.model.CodeNodeKind;
import com.codeagent.mcp.dependency.DependencyHistory;
import com.codeagent.mcp.dependency.DependencyService;
import com.codeagent.mcp.dependency.OsvClient;
import com.codeagent.mcp.findings.Finding;
import com.codeagent.mcp.findings.Finding.Evidence;
import com.codeagent.mcp.findings.Finding.Status;
import com.codeagent.mcp.findings.FindingStore;
import com.codeagent.mcp.findings.Reports;
import com.codeagent.mcp.workspace.LoadedRepository;
import com.codeagent.mcp.workspace.RepositoryRegistry;
import com.codeagent.mcp.workspace.Workspace;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.codeagent.mcp.tools.ToolDef.enumOf;
import static com.codeagent.mcp.tools.ToolDef.integer;
import static com.codeagent.mcp.tools.ToolDef.schema;
import static com.codeagent.mcp.tools.ToolDef.string;

/**
 * 채팅의 Claude 가 쓰는 도구 모음. Claude 가 판단(두뇌)을 맡고, 이 서버는 코드 그래프·파일 접근·기록(손발)을 맡는다.
 */
public class CodeAgentTools {

    private static final List<String> SEVERITIES = List.of("critical", "high", "medium", "low", "info");
    private static final List<String> CONFIDENCES = List.of("high", "medium", "low");
    private static final Map<String, Status> VERDICTS = Map.of(
            "confirmed", Status.CONFIRMED, "rejected", Status.REJECTED, "uncertain", Status.UNCERTAIN);
    private static final Map<String, Object> REPO = string("load_repository 가 돌려준 저장소 id (예: vulnerable-app)");

    private final Workspace workspace;
    private final RepositoryRegistry registry;
    private final FindingStore findings;
    private final DependencyService dependencies;

    public CodeAgentTools(Workspace workspace, RepositoryRegistry registry, FindingStore findings) {
        this(workspace, registry, findings, OsvClient.fromEnvironment());
    }

    public CodeAgentTools(Workspace workspace, RepositoryRegistry registry, FindingStore findings, OsvClient osv) {
        this.workspace = workspace;
        this.registry = registry;
        this.findings = findings;
        this.dependencies = new DependencyService(osv, new DependencyHistory(workspace.dependencyScans()));
    }

    public List<ToolDef> all() {
        return List.of(loadRepository(), listRepositories(), listSinkPaths(), listEntryPoints(), listSinks(), checkDependencies(),
                findCodeNodes(), getCallers(), getCallees(), readFile(), grepCode(), recordFinding(), submitVerdict(),
                listFindings(), exportReport(), clearFindings());
    }

    // ---- 저장소 ----

    ToolDef loadRepository() {
        return new ToolDef("load_repository", "저장소 불러오기",
                "분석할 저장소를 불러와 코드 그래프(진입점, 위험 지점, 호출 관계)를 만든다. "
                        + "언어는 파일 확장자로 판별한다: Java/Spring, Kotlin, Python(FastAPI·Flask·Django), Node.js(package.json 에 express·koa·fastify·NestJS·Next.js 등이 있으면 JS/TS 백엔드), Go(net/http·gin·echo·chi·gorilla·fiber), PHP(Laravel·Symfony·Slim·CodeIgniter·순수 스크립트), Ruby(Rails·Sinatra), C#(ASP.NET Core), 프론트엔드 JS/TS/Vue/HTML. "
                        + "path(이 컴퓨터의 폴더) 또는 git_url(공개 https 저장소, 얕은 클론) 중 하나를 준다. "
                        + "모노레포에서 일부만 볼 때는 sub_path 로 하위 폴더를 준다(코드 그래프·파일 읽기는 그 하위트리만, 라이브러리 검사는 저장소 전체). "
                        + "같은 저장소를 다시 부르면 다시 파싱(Git 이면 최신 커밋으로 다시 클론)한다. 분석의 첫 단계.",
                schema(props(
                        "path", string("분석할 폴더의 절대 경로"),
                        "git_url", string("공개 Git 저장소 https 주소 (github.com, gitlab.com, bitbucket.org)"),
                        "branch", string("git_url 의 브랜치. 생략하면 기본 브랜치"),
                        "sub_path", string("모노레포에서 분석할 하위 폴더(저장소 루트 기준 상대경로, 예: services/api). 생략하면 저장소 전체"),
                        "name", string("저장소 id 로 쓸 이름. 생략하면 폴더·저장소 이름")), List.of()),
                false, true, args -> {
            String path = args.optionalString("path").orElse(null);
            String gitUrl = args.optionalString("git_url").orElse(null);
            if ((path == null) == (gitUrl == null)) {
                throw new ToolException("path 와 git_url 중 하나만 줄 것");
            }
            String name = args.optionalString("name").orElse(null);
            String subPath = args.optionalString("sub_path").orElse(null);
            LoadedRepository repo = gitUrl != null
                    ? registry.loadGit(gitUrl, args.optionalString("branch").orElse(null), name, subPath)
                    : registry.loadLocal(path, name, subPath);
            CodeGraph.Stats s = repo.graph().stats();
            int pairs = repo.graph().sinkPaths(12, 1000).size();
            int existing = findings.list(repo.id()).size();
            StringBuilder sb = new StringBuilder();
            sb.append("저장소 id: ").append(repo.id()).append('\n')
                    .append("대상: ").append(repo.origin()).append('\n')
                    .append("언어: ").append(s.languages().isEmpty() ? "분석할 소스 없음" : String.join(", ", s.languages())).append('\n')
                    .append("파일 ").append(s.files()).append(" · 클래스 ").append(s.classes())
                    .append(" · 메서드 ").append(s.methods()).append(" · 진입점 ").append(s.entryPoints())
                    .append(" · 위험 지점 ").append(s.sinks()).append('\n')
                    .append("호출 ").append(s.callEdges()).append(" · 상속 연결 ").append(s.overrideEdges())
                    .append(" · 타입을 알 수 없는 호출 ").append(s.unresolvedCalls()).append('\n')
                    .append("진입점 → 위험 지점 경로(쌍) ").append(pairs).append("개. list_sink_paths 로 볼 수 있음\n");
            if (!s.parseErrors().isEmpty()) {
                sb.append("파싱 오류 ").append(s.parseErrors().size()).append("개: ")
                        .append(String.join("; ", s.parseErrors().subList(0, Math.min(5, s.parseErrors().size())))).append('\n');
            }
            if (existing > 0) {
                sb.append("이전에 기록한 발견 ").append(existing).append("개가 있음 (list_findings). 처음부터 다시 하려면 clear_findings\n");
                long otherCommit = findings.list(repo.id()).stream()
                        .filter(f -> f.commitSha() != null && repo.commitSha() != null && !f.commitSha().equals(repo.commitSha()))
                        .count();
                if (otherCommit > 0) {
                    sb.append("그중 ").append(otherCommit).append("개는 다른 커밋에서 기록함. 코드가 바뀌었을 수 있으니 다시 확인할 것\n");
                }
            }
            return sb.toString();
        });
    }

    ToolDef listRepositories() {
        return new ToolDef("list_repositories", "불러온 저장소 목록", "이 서버가 불러온 저장소 목록.",
                schema(props(), List.of()), true, false, args -> {
            if (registry.all().isEmpty()) {
                return "불러온 저장소 없음. load_repository 로 불러올 것";
            }
            return registry.all().stream()
                    .map(r -> r.id() + " · " + r.origin() + " · 위험 지점 " + r.graph().stats().sinks()
                            + " · 발견 " + findings.list(r.id()).size())
                    .collect(Collectors.joining("\n"));
        });
    }

    // ---- 코드 그래프 ----

    ToolDef listSinkPaths() {
        return new ToolDef("list_sink_paths", "진입점 → 위험 지점 경로",
                "외부 요청이 들어오는 진입점(HTTP API)에서 위험 지점(SQL 실행, 명령 실행, 파일 접근 등)까지 이어지는 호출 경로. "
                        + "같은 (진입점, 위험 지점) 쌍은 가장 짧은 경로 하나만, 짧은 순으로 돌려준다. 조사할 대상을 고르는 데 쓴다. "
                        + "경로는 정적 분석 결과라 틀릴 수 있으니 실제 코드로 확인해야 한다.",
                schema(props(
                        "repo", REPO,
                        "max_depth", integer("최대 호출 깊이 (기본 12, 최대 30)"),
                        "limit", integer("최대 경로 수 (기본 50, 최대 300)")), List.of("repo")),
                true, false, args -> {
            CodeGraph graph = repo(args).graph();
            List<SinkPath> paths = graph.sinkPaths(args.integer("max_depth", 12, 1, 30), args.integer("limit", 50, 1, 300));
            if (paths.isEmpty()) {
                return "진입점에서 위험 지점까지 가는 경로가 없음";
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < paths.size(); i++) {
                SinkPath p = paths.get(i);
                sb.append(i + 1).append(". ").append(entryLabel(p.entryPoint())).append("  →  ")
                        .append(sinkLabel(p.sink())).append('\n');
                sb.append("   경로: ").append(p.path().stream()
                        .filter(n -> n.kind() == CodeNodeKind.METHOD)
                        .map(n -> shortName(n, n.qualifiedName()) + "(#" + n.id() + ")")
                        .collect(Collectors.joining(" › "))).append('\n');
                sb.append("   위험 지점 위치: ").append(location(p.sink())).append(" · 코드: ").append(p.sink().prop("snippet")).append('\n');
            }
            return sb.toString();
        });
    }

    ToolDef listEntryPoints() {
        return new ToolDef("list_entry_points", "진입점 목록",
                "HTTP 진입점 목록: Spring MVC 컨트롤러·WebFlux 라우터(Java·Kotlin), FastAPI 라우트(@app.get, @router.post 등, prefix 포함), "
                        + "Flask(@app.route·블루프린트·add_url_rule·Flask-RESTful), Django(urlpatterns·include·클래스 뷰·DRF 라우터), "
                        + "Node.js(Express·Koa·Fastify·Hono·Restify 라우터와 app.use 마운트 경로, NestJS @Controller·@Get, Next.js pages/api·app/**/route.ts), "
                        + "Go(net/http ServeMux 와 Go 1.22 \"GET /x/{id}\" 패턴, gin·echo·chi·gorilla/mux·fiber 의 그룹·Mount 경로, 함수로 넘긴 라우터), "
                        + "PHP(Laravel Route 체인·group·resource, Symfony #[Route]·@Route, Slim·CodeIgniter 라우터, $_GET 을 읽는 .php 스크립트), "
                        + "Ruby(Rails config/routes.rb 의 resources·namespace·member·collection, Sinatra get '/x' do), "
                        + "C#(ASP.NET Core 컨트롤러 [Route]·[HttpGet]·기본 규칙 라우트, Minimal API MapGet·MapGroup). "
                        + "FastAPI 는 Depends(...)로 거는 의존 함수(인증 확인 등)를 같이 보여준다. Depends 가 없으면 인증 없이 열린 엔드포인트일 수 있다. "
                        + "Flask·Django·Node.js·Go·PHP·Ruby·C# 는 인증 단서(login_required, permission_classes, LoginRequiredMixin, before_request, 라우트·그룹·마운트 미들웨어, @UseGuards, Laravel middleware, Symfony IsGranted, Rails before_action·authenticate, Sinatra before, [Authorize]·RequireAuthorization 등)를 보여준다. "
                        + "단서가 없어도 전역 설정(미들웨어, DEFAULT_PERMISSION_CLASSES)이 막을 수 있으니 확인한다.",
                schema(props("repo", REPO), List.of("repo")), true, false, args -> {
            List<Node> entries = repo(args).graph().nodes(CodeNodeKind.ENTRY_POINT);
            return entries.isEmpty() ? "진입점 없음" : entries.stream()
                    .map(n -> "#" + n.id() + " " + entryLabel(n) + " · " + shortName(n, n.prop("handler")) + " · " + location(n)
                            + dependencies(n))
                    .collect(Collectors.joining("\n"));
        });
    }

    ToolDef listSinks() {
        return new ToolDef("list_sinks", "위험 지점 목록",
                "위험한 API 를 호출하는 위치 목록. 분류: SQL, COMMAND, PATH, DESERIALIZATION, SSRF, CODE_INJECTION, "
                        + "EXPRESSION_INJECTION, JNDI, OPEN_REDIRECT, XXE, XSS, WEAK_CRYPTO(약한 해시·암호), WEAK_RANDOM(예측 가능한 난수), "
                        + "IDOR(Spring Data 저장소의 findById·deleteById 등 id 접근, 소유자 확인 누락 후보). "
                        + "Python 도 같은 분류를 쓴다(예: subprocess·os.system → COMMAND, requests·httpx → SSRF, open·FileResponse → PATH, "
                        + "문자열을 조립해 execute 에 넘김·sqlalchemy.text → SQL, pickle·yaml.load → DESERIALIZATION). "
                        + "Node.js 도 같은 분류에 더해 NOSQL_INJECTION(요청 값을 그대로 넘긴 find·findOne 등), PROTOTYPE_POLLUTION(요청 값을 lodash merge 등으로 합침)을 쓴다 "
                        + "(예: child_process → COMMAND, 조립한 문자열의 query·execute → SQL, axios·fetch → SSRF, fs·res.sendFile → PATH, node-serialize → DESERIALIZATION). "
                        + "Go 도 같은 분류를 쓴다(os/exec → COMMAND, fmt.Sprintf·+ 로 만든 문자열의 Query·Exec → SQL, os.Open·ReadFile·c.File → PATH, http.Get·NewRequest → SSRF, "
                        + "template.HTML·HTML 응답에 요청 값 → XSS, 요청 값을 template.Parse → CODE_INJECTION(CWE-1336), md5·sha1·InsecureSkipVerify → WEAK_CRYPTO, math/rand → WEAK_RANDOM). "
                        + "PHP 도 같은 분류를 쓴다(exec·system·백틱 → COMMAND, eval·include $x → CODE_INJECTION, 보간·연결로 만든 쿼리의 mysqli_query·PDO·DB::select·whereRaw → SQL, "
                        + "file_get_contents·fopen → PATH, curl·Http::get → SSRF, unserialize → DESERIALIZATION, LIBXML_NOENT → XXE, redirect·header('Location') → OPEN_REDIRECT, "
                        + "요청 값을 echo·response() → XSS). "
                        + "Ruby 도 같은 분류를 쓴다(system·백틱·Kernel#open → COMMAND, eval·ERB.new·render inline: → CODE_INJECTION, 보간한 where·상수가 아닌 order → SQL, "
                        + "File.*·send_file → PATH, Net::HTTP·URI.open → SSRF, Marshal.load → DESERIALIZATION, 요청 값을 redirect_to → OPEN_REDIRECT, 요청 값에 html_safe·raw → XSS). "
                        + "C# 도 같은 분류를 쓴다(Process.Start·ProcessStartInfo → COMMAND, CSharpScript → CODE_INJECTION, 조립한 문자열의 FromSqlRaw·Dapper·SqlCommand → SQL "
                        + "(FromSqlInterpolated 는 안전), File.*·PhysicalFile → PATH, HttpClient → SSRF, TypeNameHandling 을 켠 JSON.NET·BinaryFormatter → DESERIALIZATION, "
                        + "XmlUrlResolver 를 켠 XmlDocument → XXE, 요청 값을 Redirect → OPEN_REDIRECT (LocalRedirect 는 안전), Content(x, \"text/html\") → XSS). "
                        + "프론트엔드(JS/TS/Vue/HTML) 코드의 위험 지점([프론트엔드]: XSS, CODE_INJECTION, OPEN_REDIRECT, TOKEN_STORAGE, "
                        + "POSTMESSAGE, HARDCODED_SECRET)은 HTTP 진입점 경로가 없으므로 list_sink_paths 에 나오지 않는다. "
                        + "[네트워크] 는 모든 언어에서 웹 프레임워크 밖에 여는 소켓·원격 디버거(LISTENER), 리버스 셸 흔적(BACKDOOR), "
                        + "Dockerfile·docker-compose·Terraform 이 밖에 연 DB·캐시·SSH·디버거 포트(EXPOSED_PORT)다. 역시 진입점 경로가 없다. "
                        + "진입점에서 닿지 않는 위험 지점도 포함한다.",
                schema(props("repo", REPO, "category", string("분류로 거르기 (예: SQL)")), List.of("repo")),
                true, false, args -> {
            String category = args.optionalString("category").map(c -> c.toUpperCase(Locale.ROOT)).orElse(null);
            List<Node> sinks = repo(args).graph().nodes(CodeNodeKind.SINK).stream()
                    .filter(n -> category == null || category.equals(n.prop("category")))
                    .toList();
            return sinks.isEmpty() ? "위험 지점 없음" : sinks.stream()
                    .map(n -> "#" + n.id() + " " + ("true".equals(n.prop("frontend")) ? "[프론트엔드] " : "")
                            + ("true".equals(n.prop("network")) ? "[네트워크] " : "") + sinkLabel(n)
                            + " · " + shortName(n, n.prop("method")) + " · " + location(n)
                            + "\n    " + n.prop("snippet"))
                    .collect(Collectors.joining("\n"));
        });
    }

    ToolDef checkDependencies() {
        return new ToolDef("check_dependencies", "라이브러리 취약점",
                "pom.xml·build.gradle·gradle/libs.versions.toml·gradle.lockfile, npm 의 package-lock.json·yarn.lock·pnpm-lock.yaml·package.json 에서 라이브러리와 버전을 읽고, "
                        + "공개 취약점 DB(OSV, https://osv.dev)에 알려진 취약점(CVE·GHSA, 심각도, 고친 버전)이 있는 것을 보여준다 (OWASP A03). "
                        + "OSV 에는 라이브러리 좌표와 버전만 보내고 소스코드는 보내지 않는다. "
                        + "검사할 때마다 기록을 남기고 지난 검사와 비교해 바뀐 버전·새 취약점·해결된 취약점을 알려준다. "
                        + "취약한 라이브러리가 있으면, 그 취약점이 터지는 기능을 코드가 실제로 쓰는지 read_file·grep_code 로 확인한다.",
                // 검사 기록을 파일로 남기므로 읽기 전용이 아니다
                schema(props("repo", REPO), List.of("repo")), false, true,
                args -> {
                    LoadedRepository repo = repo(args);
                    return DependencyService.summarize(dependencies.scan(repo.id(), repo.root(), repo.commitSha()));
                });
    }

    ToolDef findCodeNodes() {
        return new ToolDef("find_code_nodes", "코드 노드 찾기",
                "이름으로 클래스·메서드·진입점·위험 지점을 찾는다 (대소문자 무시, 부분 일치). "
                        + "메서드 이름은 'Class#method(ParamType)' 형식이다.",
                schema(props(
                        "repo", REPO,
                        "query", string("찾을 이름 일부 (예: UserServiceImpl#findByName)"),
                        "kind", enumOf("노드 종류로 거르기", List.of("CLASS", "METHOD", "ENTRY_POINT", "SINK"))),
                        List.of("repo", "query")),
                true, false, args -> {
            CodeNodeKind kind = args.optionalString("kind").map(k -> CodeNodeKind.valueOf(k.toUpperCase(Locale.ROOT))).orElse(null);
            List<Node> found = repo(args).graph().find(args.string("query"), kind).stream()
                    .filter(n -> n.kind() != CodeNodeKind.FILE)
                    .limit(30)
                    .toList();
            return found.isEmpty() ? "찾지 못함" : found.stream().map(CodeAgentTools::nodeLine).collect(Collectors.joining("\n"));
        });
    }

    ToolDef getCallers() {
        return new ToolDef("get_callers", "호출하는 쪽",
                "이 메서드를 호출하는 메서드와 진입점. 인터페이스(상위 타입) 메서드를 통한 호출도 포함한다.",
                schema(props("repo", REPO, "node", string("노드 번호(예: 12) 또는 이름 (예: UserServiceImpl#findByName)")),
                        List.of("repo", "node")),
                true, false, args -> {
            CodeGraph graph = repo(args).graph();
            Node node = resolveNode(graph, args.string("node"));
            List<Node> callers = graph.callers(node.id());
            return nodeLine(node) + "\n를 호출하는 쪽:\n"
                    + (callers.isEmpty() ? "  (없음)" : callers.stream().map(n -> "  " + nodeLine(n)).collect(Collectors.joining("\n")));
        });
    }

    ToolDef getCallees() {
        return new ToolDef("get_callees", "호출되는 쪽",
                "이 메서드가 호출하는 프로젝트 메서드와 위험 지점. 인터페이스 메서드면 구현 메서드도 포함한다. "
                        + "라이브러리 호출 중 위험 지점이 아닌 것은 나오지 않는다.",
                schema(props("repo", REPO, "node", string("노드 번호 또는 이름")), List.of("repo", "node")),
                true, false, args -> {
            CodeGraph graph = repo(args).graph();
            Node node = resolveNode(graph, args.string("node"));
            List<Node> callees = graph.callees(node.id());
            return nodeLine(node) + "\n가 호출하는 쪽:\n"
                    + (callees.isEmpty() ? "  (없음)" : callees.stream().map(n -> "  " + nodeLine(n)).collect(Collectors.joining("\n")));
        });
    }

    // ---- 파일 ----

    ToolDef readFile() {
        return new ToolDef("read_file", "파일 읽기",
                "저장소의 파일을 줄 번호와 함께 읽는다. 한 번에 최대 400줄. 판단은 반드시 실제 코드를 읽고 한다.",
                schema(props(
                        "repo", REPO,
                        "path", string("저장소 루트 기준 경로 (예: src/main/java/com/example/UserService.java)"),
                        "start_line", integer("시작 줄 (기본 1)"),
                        "end_line", integer("끝 줄 (기본 시작 줄 + 199)")), List.of("repo", "path")),
                true, false, args -> {
            int start = args.integer("start_line", 1, 1, Integer.MAX_VALUE);
            int end = args.integer("end_line", start + 199, start, Integer.MAX_VALUE);
            return RepoFiles.read(repo(args).analyzedRoot(), args.string("path"), start, end);
        });
    }

    ToolDef grepCode() {
        return new ToolDef("grep_code", "코드 검색",
                "정규식(Java 정규식 문법)과 일치하는 줄을 '경로:줄: 내용' 으로 찾는다. 최대 80개. 입력 검증(@Valid, Pydantic), "
                        + "보안 설정(SecurityFilterChain, Depends), 필터·인터셉터·미들웨어 같은 방어 장치를 찾는 데 쓴다.",
                schema(props(
                        "repo", REPO,
                        "pattern", string("정규식 (예: @Valid|@Pattern|SecurityFilterChain, Depends\\(|shell=True)"),
                        "file_glob", string("대상 파일 glob, 저장소 루트 기준 (기본: 저장소 언어의 소스 **.java / **.py / **.{js,ts,mjs,cjs} / **.go / **.php / **.rb / **.cs, 예: **.yml, src/main/resources/**)")),
                        List.of("repo", "pattern")),
                true, false, args -> {
            LoadedRepository repo = repo(args);
            return RepoFiles.grep(repo.analyzedRoot(), args.string("pattern"),
                    args.optionalString("file_glob").orElse(defaultGlob(repo.graph().stats().languages())));
        });
    }

    // ---- 발견 ----

    ToolDef recordFinding() {
        Map<String, Object> evidenceItem = Map.of("type", "object",
                "properties", Map.of(
                        "file", string("저장소 루트 기준 파일 경로"),
                        "line", integer("줄 번호"),
                        "note", string("이 줄이 왜 근거인지")),
                "required", List.of("file", "line", "note"));
        return new ToolDef("record_finding", "발견 기록",
                "공격 가능한 취약점을 발견으로 기록한다 (검증 대기 상태). 외부 입력이 검증·이스케이프 없이 위험 지점까지 "
                        + "도달하는 것, 또는 하드코딩된 비밀값처럼 코드 자체의 약점을 직접 확인했을 때만 쓴다. 막는 장치가 있거나 확신이 없으면 기록하지 않는다. "
                        + "약점 하나(위치 하나 + CWE 하나)에 발견 하나: 인증·소유자 확인 누락과 같은 핸들러의 인젝션, 비밀값과 약한 알고리즘은 따로 기록한다. "
                        + "기록한 발견은 submit_verdict 로 따로 검증한다.",
                schema(props(
                        "repo", REPO,
                        "title", string("취약점 제목 (예: 사용자 검색 API의 SQL 인젝션)"),
                        "cwe", string("CWE 번호 (예: CWE-89)"),
                        "severity", enumOf("심각도", SEVERITIES),
                        "confidence", enumOf("공격 가능하다는 확신", CONFIDENCES),
                        "description", string("입력이 어디서 들어와 어떤 경로로 위험 지점에 닿는지"),
                        "exploit_scenario", string("구체적인 공격 요청 예시"),
                        "evidence", Map.of("type", "array", "items", evidenceItem, "description", "근거 코드 위치 (1개 이상)"),
                        "entry_point", string("진입점 (예: GET /api/users/search)"),
                        "sink", string("위험 지점 API (예: JdbcTemplate.queryForList)")),
                        List.of("repo", "title", "cwe", "severity", "confidence", "description", "evidence")),
                false, false, args -> {
            LoadedRepository repo = repo(args);
            List<Evidence> evidence = new ArrayList<>();
            for (Map<String, Object> e : args.objectList("evidence")) {
                Args item = new Args(e);
                String file = item.string("file");
                RepoFiles.resolve(repo.analyzedRoot(), file); // 저장소 안 경로인지 확인
                evidence.add(new Evidence(file.replace('\\', '/'), item.integer("line", 1, 1, Integer.MAX_VALUE), item.string("note")));
            }
            if (evidence.isEmpty()) {
                throw new ToolException("evidence 에 근거 코드 위치가 하나 이상 있어야 함");
            }
            Finding finding = findings.add(repo.id(), new Finding(null, args.string("title"), args.string("cwe").toUpperCase(Locale.ROOT),
                    args.oneOf("severity", Set.copyOf(SEVERITIES)), args.oneOf("confidence", Set.copyOf(CONFIDENCES)),
                    args.string("description"), args.optionalString("exploit_scenario").orElse(null), evidence,
                    args.optionalString("entry_point").orElse(null), args.optionalString("sink").orElse(null),
                    Status.OPEN, null, null, repo.commitSha()));
            return "발견 " + finding.id() + " 기록함 (검증 대기). 조사를 마친 뒤 반대 입장에서 다시 확인하고 submit_verdict 로 판정할 것";
        });
    }

    ToolDef submitVerdict() {
        return new ToolDef("submit_verdict", "발견 판정",
                "발견을 다시 검증한 결과를 기록한다. 보고서를 그대로 믿지 말고 코드를 직접 다시 읽은 뒤 판정한다. "
                        + "confirmed: 외부 입력으로 실제 공격 가능함을 확인. rejected: 방어 장치가 막거나 입력이 외부에서 오지 않음(오탐). "
                        + "uncertain: 판단에 필요한 코드가 저장소에 없는 등 근거 부족. "
                        + "reasoning 에는 다시 읽은 코드 위치(파일:줄)와 검증에서 새로 확인한 것을 적는다. 발견 설명을 되풀이하면 받지 않는다.",
                schema(props(
                        "repo", REPO,
                        "finding_id", string("발견 id (예: F1)"),
                        "verdict", enumOf("판정", List.of("confirmed", "rejected", "uncertain")),
                        "reasoning", string("판정 근거 (파일:줄 포함)"),
                        "blocking_controls", string("확인한 방어 장치와 그것이 공격을 막는지"),
                        "severity", enumOf("검증 후 다시 매긴 심각도 (바꿀 때만)", SEVERITIES),
                        "verifier", enumOf("누가 검증했는지: independent(조사하지 않은 서브에이전트·사람), self(조사한 쪽이 다시 확인, 기본)",
                                List.of("independent", "self"))),
                        List.of("repo", "finding_id", "verdict", "reasoning")),
                false, false, args -> {
            LoadedRepository repo = repo(args);
            Status status = VERDICTS.get(args.oneOf("verdict", VERDICTS.keySet()));
            String findingId = args.string("finding_id");
            String reasoning = args.string("reasoning");
            Finding target = findings.list(repo.id()).stream().filter(x -> x.id().equalsIgnoreCase(findingId)).findFirst().orElse(null);
            if (target != null) {
                checkReasoning(reasoning, target);
            }
            String verifier = args.optionalOneOf("verifier", Set.of("independent", "self")).orElse("self");
            Finding f = findings.verdict(repo.id(), findingId, status, reasoning,
                    args.optionalString("blocking_controls").orElse(null),
                    args.optionalOneOf("severity", Set.copyOf(SEVERITIES)).orElse(null), verifier);
            return f.id() + " 판정 기록함: " + Reports.label(f.status()) + " (심각도 " + f.effectiveSeverity() + ", "
                    + (f.verification().independent() ? "독립 검증" : "조사한 쪽이 다시 확인") + ")";
        });
    }

    /** 파일:줄 (예: routes/login.ts:34, UserService.java:120) */
    private static final java.util.regex.Pattern FILE_LINE = java.util.regex.Pattern.compile("[\\w./-]+\\.[A-Za-z0-9]+:\\d+");

    /**
     * 판정 근거가 실제로 코드를 다시 읽은 결과인지 본다. 파일:줄이 없거나, 발견 제목·설명을 빼면 남는 말이 거의 없으면 받지 않는다
     * (한 번에 스크립트로 같은 문구를 붙여 넣은 판정을 막는다).
     */
    static void checkReasoning(String reasoning, Finding finding) {
        if (!FILE_LINE.matcher(reasoning).find()) {
            throw new ToolException("reasoning 에 다시 읽은 코드 위치(파일:줄)를 하나 이상 적을 것 (예: routes/login.ts:34)");
        }
        String rest = squash(reasoning);
        for (String known : new String[]{finding.description(), finding.title(), finding.exploitScenario()}) {
            if (known != null && !known.isBlank()) {
                rest = rest.replace(squash(known), " ");
            }
        }
        rest = FILE_LINE.matcher(rest).replaceAll(" ").replaceAll("[\\s\\p{Punct}]+", "");
        if (rest.length() < 20) {
            throw new ToolException("reasoning 이 발견 내용을 되풀이함. 검증에서 새로 확인한 것(입력 출처, 도달 가능성, 방어 장치, 영향)을 적을 것");
        }
    }

    private static String squash(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
    }

    ToolDef listFindings() {
        return new ToolDef("list_findings", "발견 목록",
                "기록한 발견 목록. 확정 → 검증 대기 → 판단 불가 → 기각 순, 같은 판정 안에서는 심각도 순.",
                schema(props(
                        "repo", REPO,
                        "status", enumOf("판정으로 거르기", List.of("OPEN", "CONFIRMED", "REJECTED", "UNCERTAIN")),
                        "detail", Map.of("type", "boolean", "description", "설명·근거·검증 내용까지 보여줄지 (기본 false)")),
                        List.of("repo")),
                true, false, args -> {
            LoadedRepository repo = repo(args);
            String status = args.optionalString("status").map(s -> s.toUpperCase(Locale.ROOT)).orElse(null);
            List<Finding> list = Reports.sorted(findings.list(repo.id())).stream()
                    .filter(f -> status == null || f.status().name().equals(status))
                    .toList();
            if (list.isEmpty()) {
                return "발견 없음";
            }
            if (Boolean.parseBoolean(args.optionalString("detail").orElse("false"))) {
                return Reports.markdown(repo, list, true);
            }
            return list.stream()
                    .map(f -> f.id() + " [" + Reports.label(f.status()) + "] " + f.effectiveSeverity() + " " + f.cwe() + " " + f.title()
                            + (f.entryPoint() == null ? "" : " · " + f.entryPoint()))
                    .collect(Collectors.joining("\n"));
        });
    }

    ToolDef exportReport() {
        return new ToolDef("export_report", "보고서 내보내기",
                "발견을 보고서 파일로 저장하고 경로를 돌려준다. markdown 은 내용도 함께 돌려준다. "
                        + "sarif 는 GitHub 코드 스캐닝 등에 올릴 수 있는 SARIF 2.1.0 (기각된 발견 제외).",
                schema(props(
                        "repo", REPO,
                        "format", enumOf("형식 (기본 markdown)", List.of("markdown", "sarif")),
                        "include_rejected", Map.of("type", "boolean", "description", "markdown 에 기각된 발견도 넣을지 (기본 false)")),
                        List.of("repo")),
                false, false, args -> {
            LoadedRepository repo = repo(args);
            String format = args.optionalOneOf("format", Set.of("markdown", "sarif")).orElse("markdown");
            List<Finding> list = findings.list(repo.id());
            String content = format.equals("sarif")
                    ? Reports.sarif(repo, list)
                    : Reports.markdown(repo, list, Boolean.parseBoolean(args.optionalString("include_rejected").orElse("false")));
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            Path file = workspace.reports().resolve(repo.id() + "-" + stamp + (format.equals("sarif") ? ".sarif" : ".md"));
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(file, content, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return "저장함: " + file.toAbsolutePath() + (format.equals("sarif") ? "" : "\n\n" + content);
        });
    }

    ToolDef clearFindings() {
        return new ToolDef("clear_findings", "발견 모두 지우기",
                "이 저장소의 발견을 모두 지운다. 처음부터 다시 분석할 때만, 사용자가 원할 때 쓴다.",
                schema(props("repo", REPO), List.of("repo")), false, false,
                args -> "발견 " + findings.clear(repo(args).id()) + "개를 지움");
    }

    // ---- 헬퍼 ----

    private LoadedRepository repo(Args args) {
        return registry.get(args.string("repo"));
    }

    static Node resolveNode(CodeGraph graph, String ref) {
        String r = ref.strip().replaceFirst("^#", "");
        if (r.matches("\\d+")) {
            return graph.node(Integer.parseInt(r)).orElseThrow(() -> new ToolException("노드 없음: #" + r));
        }
        List<Node> found = graph.find(r, null).stream()
                .filter(n -> n.kind() == CodeNodeKind.METHOD || n.kind() == CodeNodeKind.ENTRY_POINT || n.kind() == CodeNodeKind.SINK)
                .toList();
        if (found.isEmpty()) {
            throw new ToolException("찾지 못함: " + ref + ". find_code_nodes 로 이름을 확인할 것");
        }
        List<Node> exact = found.stream().filter(n -> shortName(n, n.qualifiedName()).toLowerCase(Locale.ROOT)
                .startsWith(r.toLowerCase(Locale.ROOT)) || n.qualifiedName().equalsIgnoreCase(r)).toList();
        List<Node> candidates = exact.isEmpty() ? found : exact;
        // 메서드 이름은 그 안의 위험 지점 이름에도 들어가므로, 메서드가 하나뿐이면 메서드를 고른다
        List<Node> methods = candidates.stream().filter(n -> n.kind() == CodeNodeKind.METHOD).toList();
        if (methods.size() == 1) {
            return methods.get(0);
        }
        if (candidates.size() > 1 && !candidates.get(0).qualifiedName().equalsIgnoreCase(r)) {
            throw new ToolException("여러 개가 일치함. 번호로 다시 지정할 것:\n" + candidates.stream().limit(10)
                    .map(CodeAgentTools::nodeLine).collect(Collectors.joining("\n")));
        }
        return candidates.get(0);
    }

    static String nodeLine(Node n) {
        String name = switch (n.kind()) {
            case ENTRY_POINT -> entryLabel(n) + " → " + n.prop("handler");
            case SINK -> sinkLabel(n) + " (" + n.prop("method") + ")";
            default -> n.qualifiedName();
        };
        String loc = location(n);
        return "#" + n.id() + " " + n.kind() + " " + name + (loc.isEmpty() ? "" : "  [" + loc + "]");
    }

    static String entryLabel(Node n) {
        return n.prop("httpMethod") + " " + n.prop("path");
    }

    static String sinkLabel(Node n) {
        return "[" + n.prop("category") + " " + n.prop("cwe") + "] " + n.prop("api");
    }

    static String location(Node n) {
        if (n.filePath() == null) {
            return "";
        }
        return n.line() == null ? n.filePath() : n.filePath() + ":" + n.line();
    }

    /** grep_code 의 기본 대상: 저장소에서 찾은 백엔드 언어의 소스 */
    static String defaultGlob(java.util.Set<String> languages) {
        java.util.List<String> extensions = new java.util.ArrayList<>();
        if (languages.contains("java") || !(languages.contains("python") || languages.contains("kotlin") || languages.contains("node") || languages.contains("go") || languages.contains("php")
                || languages.contains("ruby") || languages.contains("csharp"))) {
            extensions.add("java");
        }
        if (languages.contains("kotlin")) {
            extensions.add("kt");
        }
        if (languages.contains("python")) {
            extensions.add("py");
        }
        if (languages.contains("node")) {
            extensions.addAll(List.of("js", "ts", "mjs", "cjs"));
        }
        if (languages.contains("go")) {
            extensions.add("go");
        }
        if (languages.contains("php")) {
            extensions.add("php");
        }
        if (languages.contains("ruby")) {
            extensions.add("rb");
        }
        if (languages.contains("csharp")) {
            extensions.add("cs");
        }
        return extensions.size() == 1 ? "**." + extensions.get(0) : "**.{" + String.join(",", extensions) + "}";
    }

    /** FastAPI 진입점의 Depends(...) 의존 함수, Flask·Django 진입점의 인증 단서 */
    static String dependencies(Node n) {
        if (n.props().get("guards") instanceof List<?> guards) {
            return guards.isEmpty() ? " · 인증 단서 없음(전역 설정은 따로 확인)"
                    : " · 인증 단서: " + guards.stream().map(String::valueOf).collect(Collectors.joining(", "));
        }
        Object deps = n.props().get("dependencies");
        if (!(deps instanceof List<?> list)) {
            return "";
        }
        return list.isEmpty() ? " · Depends 없음"
                : " · Depends: " + list.stream().map(d -> shortName(n, String.valueOf(d))).collect(Collectors.joining(", "));
    }

    /**
     * Python 이름은 마지막 두 부분 (app.routers.scan.run_nmap → scan.run_nmap, app.repo.UserRepo.delete → UserRepo.delete),
     * Node·Go 이름은 마지막 폴더·파일 이름부터 (src/routes/products.js#GET /search → products.js#GET /search,
     * internal/handlers#Handler.Search → handlers#Handler.Search), PHP 이름은 클래스 이름부터
     * (App\\Http\\Controllers\\UserController#show → UserController#show)
     */
    static String shortName(Node n, String qualifiedName) {
        if (qualifiedName != null && ("php".equals(n.prop("language")) || "ruby".equals(n.prop("language")))) {
            // PHP 는 namespace, Ruby 는 module 을 뗀다 (Api::ProductsController#search → ProductsController#search)
            int hash = qualifiedName.indexOf('#');
            String owner = hash < 0 ? qualifiedName : qualifiedName.substring(0, hash);
            int colons = owner.lastIndexOf("::");
            int cut = Math.max(Math.max(owner.lastIndexOf('\\'), owner.lastIndexOf('/')), colons < 0 ? -1 : colons + 1);
            return owner.substring(cut + 1) + (hash < 0 ? "" : qualifiedName.substring(hash));
        }
        boolean csharpFile = "csharp".equals(n.prop("language")) && qualifiedName != null
                && (qualifiedName.indexOf('#') < 0 ? qualifiedName : qualifiedName.substring(0, qualifiedName.indexOf('#'))).endsWith(".cs");
        if (qualifiedName != null && ("node".equals(n.prop("language")) || "go".equals(n.prop("language")) || csharpFile)) {
            int hash = qualifiedName.indexOf('#');
            String file = hash < 0 ? qualifiedName : qualifiedName.substring(0, hash);
            return file.substring(file.lastIndexOf('/') + 1) + (hash < 0 ? "" : qualifiedName.substring(hash));
        }
        if (qualifiedName == null || !"python".equals(n.prop("language"))) {
            return shortName(qualifiedName);
        }
        String[] parts = qualifiedName.split("\\.");
        return parts.length <= 2 ? qualifiedName : parts[parts.length - 2] + "." + parts[parts.length - 1];
    }

    /** com.example.UserServiceImpl#search(String) → UserServiceImpl#search(String) */
    static String shortName(String qualifiedName) {
        if (qualifiedName == null) {
            return "";
        }
        int hash = qualifiedName.indexOf('#');
        String owner = hash < 0 ? qualifiedName : qualifiedName.substring(0, hash);
        String simple = owner.substring(owner.lastIndexOf('.') + 1);
        return hash < 0 ? simple : simple + qualifiedName.substring(hash);
    }

    /** 순서를 지키는 properties 맵 (이름, 스키마, 이름, 스키마, ...) */
    @SuppressWarnings("unchecked")
    static Map<String, Map<String, Object>> props(Object... pairs) {
        Map<String, Map<String, Object>> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], (Map<String, Object>) pairs[i + 1]);
        }
        return map;
    }
}
