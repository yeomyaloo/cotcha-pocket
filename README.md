<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/cotcha-logo-dark.svg">
    <img src="docs/images/cotcha-logo.svg" alt="Cotcha" width="260">
  </picture>
</p>

# cotcha-pocket

> **Cotcha** = *"Caught ya!"* Cotcha follows untrusted input from where it enters your code to where it can do damage, catches the security bugs on the way, and keeps them in a jar.
> *Every bug ends up in the jar.*

| Repository | The name means | Role |
|---|---|---|
| [cotcha-trail](https://github.com/yeomyaloo/cotcha-trail) | the trail a bug leaves behind | Shared engine: parses code into a graph of entry points, sinks and the calls between them |
| [cotcha-net](https://github.com/yeomyaloo/cotcha-net) | the bug-catching net | Server: Planner, Worker and Verifier agents sweep the code and double-check every catch (REST API, DB) |
| [cotcha-pocket (this repo)](https://github.com/yeomyaloo/cotcha-pocket) | the bug box in your pocket | Claude Code plugin / MCP server: run the audit right from chat |
| [cotcha-jar](https://github.com/yeomyaloo/cotcha-jar) | the jar where caught bugs go | Web UI: paths, findings and approvals at a glance |
| [cotcha-pinch](https://github.com/yeomyaloo/cotcha-pinch) | the touchscreen pinch, and catching a bug between two fingers | Mobile: Claude Code plugin / MCP server for Android (soon iOS) apps |

**An AI code security audit agent you run from chat (Claude Code plugin + MCP server)**

[English](#english) · [한국어](#한국어)

<a id="english"></a>

Connect it to Claude Code (or Claude Desktop) and say *"audit this repository for security issues"*. Claude uses this server's tools to follow **entry point → dangerous API (sink)** paths through Java/Spring, Kotlin, Python (FastAPI, Flask, Django) , Node.js (Express, Koa, Fastify, NestJS, Next.js) , Go (net/http, gin, echo, chi, gorilla/mux, fiber) , PHP (Laravel, Symfony, Slim, CodeIgniter) , Ruby (Rails, Sinatra) or C# (ASP.NET Core) code, records vulnerabilities, re-verifies each one from the opposite side, and writes a report.

- **Runs on your Claude Code login.** A Claude subscription (Pro, Max, Team, …) or an API key, whichever Claude Code uses. There is no separate API key to configure.
- **No database, no server to host.** Only Java is required. The code graph lives in memory and findings are saved as JSON files.
- A **standalone version** of [cotcha-net](https://github.com/yeomyaloo/cotcha-net) (Spring Boot backend + PostgreSQL + Anthropic API) that shares the same code graph engine.

## How it works: Claude is the brain, the MCP server is the hands

```
 ┌──────────── Chat app (Claude Code / Claude Desktop) ────────────┐
 │  Claude = brain                                                  │
 │  · plans which paths to investigate, asks you to approve the plan│
 │  · judges whether code is exploitable (worker role)              │
 │  · switches sides and re-verifies each finding (verifier role)   │
 └────────────────┬──────────────────────────────────▲──────────────┘
                  │ tool calls (MCP over stdio)        │ text results
 ┌────────────────▼──────────────────────────────────┴──────────────┐
 │  cotcha-pocket = hands                                           │
 │  · code graph: entry points, sinks, call edges (cotcha-trail)  │
 │  · file read / grep, scoped to the repository                     │
 │  · findings and verdicts (~/.mcp-code-agent/findings/*.json)      │
 │  · reports (Markdown, SARIF 2.1.0)                                │
 └───────────────────────────────────────────────────────────────────┘
```

| | cotcha-net | cotcha-pocket |
|---|---|---|
| Brain (LLM) | The backend calls the Anthropic API (API key) | Claude in your chat app (subscription or API key login) |
| Agent loop | Backend `AgentLoop` | The chat app |
| Planner / Worker / Verifier | Separate agents run by the backend | Claude takes each role in turn (Claude Code can split them into subagents) |
| Human approval | Optional `requireApproval`: the job waits at `WAITING_APPROVAL` until you approve (or drop tasks / reject) in the web UI | Claude shows the numbered plan in chat and waits for your OK; reply with items to drop or add, or reject it |
| Storage | PostgreSQL | Memory + JSON files |
| UI | Web ([cotcha-jar](https://github.com/yeomyaloo/cotcha-jar)) | The chat window |

## Install

**Requirement: Java 17 or later** on your `PATH` (check with `java -version`).

### Claude Code plugin (recommended)

```bash
claude plugin marketplace add yeomyaloo/cotcha-pocket
claude plugin install cotcha@cotcha
```

Or inside a Claude Code session:

```
/plugin marketplace add yeomyaloo/cotcha-pocket
/plugin install cotcha@cotcha
```

Start a new session (or run `/reload-plugins`). The plugin brings:

- the **`cotcha` MCP server** with 16 tools (prebuilt in `server/lib`, no build step), and
- the **`security-audit` skill**, which guides the audit: plan → investigate → verify → report.

**You do not start any server yourself.** Claude Code launches the MCP server (a small Java process) in the background when a session starts and stops it when the session ends.

To check the connection, run `/mcp` inside Claude Code: `plugin:cotcha:cotcha` should show as connected. If it shows as failed, Claude Code usually could not find `java`: install Java 17 or later, make sure `java -version` works in a new terminal, then restart Claude Code.

To update later, refresh the marketplace first (otherwise Claude Code keeps comparing against its old copy and says there is nothing new), then update and restart Claude Code:

```bash
claude plugin marketplace update cotcha
claude plugin update cotcha@cotcha
```

> Looking for the web UI instead? That is a different setup with a real server (PostgreSQL + backend + web UI) started by `docker compose up`, and it needs an Anthropic API key. See [cotcha-net](https://github.com/yeomyaloo/cotcha-net#quick-start-with-docker-recommended).

### Claude Desktop (manual)

Claude Desktop's chat does not load plugin-provided local MCP servers, so add the server yourself. Clone this repository, then open Settings → Developer → Edit Config, add the following to `claude_desktop_config.json`, and restart the app:

```json
{
  "mcpServers": {
    "cotcha": {
      "command": "java",
      "args": ["-Dfile.encoding=UTF-8", "-cp", "C:/path/to/cotcha-pocket/server/lib/*", "com.codeagent.mcp.McpCodeAgent"]
    }
  }
}
```

### Claude Code without the plugin (manual)

```bash
claude mcp add cotcha --scope user -- java -Dfile.encoding=UTF-8 -cp "C:/path/to/cotcha-pocket/server/lib/*" com.codeagent.mcp.McpCodeAgent
```

## Usage

Just ask in chat:

```
Audit https://github.com/spring-projects/spring-petclinic for security vulnerabilities
```

```
Find only SQL injection in C:/work/my-api
```

Before reading any code, Claude shows the plan (a numbered list of paths and endpoints to check) and waits for your approval. Reply "ok", or "drop 3 and 5", "also check the admin API", or "stop". If you don't want to be asked, say so in the request ("…, no need to confirm the plan").

With the plugin, the `security-audit` skill kicks in for requests like these. You can also call it directly with `/cotcha:security-audit`. The MCP server also exposes two prompts, `security_audit` (target, max_paths) and `verify_findings` (repo).

### Example result

A real run of this MCP server from Claude Code (`claude -p`) against the deliberately vulnerable test app (`src/test/resources/fixtures/vulnerable-app`). It took 27 turns, about one minute.

- Claude investigated the entry point → sink paths and the sinks no entry point reaches, and recorded 5 findings.
- It then switched sides and re-verified them:
  - **2 confirmed**: SQL injection, command argument injection
  - **1 uncertain**: path traversal; whether it is blocked depends on server settings outside the repository
  - **2 rejected**: dangerous code that nothing calls

![Example report](docs/images/report-summary.png)

Full report: [Markdown](docs/examples/vulnerable-app-report.md) · [image](docs/images/report-example.png) (the report text is in Korean because the run was in Korean; Claude answers in your language)

## Tools

Tool arguments are checked against each tool's schema before it runs. An unknown argument is an error, not silently ignored, and the message lists every problem at once with a suggestion (`reason` → "did you mean `reasoning`?"), missing required arguments, allowed values, fields inside `evidence` items, and the tool's full argument list with an example item.

| Tool | What it does | Read-only |
|---|---|---|
| `load_repository` | Load a folder path or a public Git https URL (shallow clone) and build the code graph. Languages are detected by file extension (Java/Spring, Kotlin, Python FastAPI/Flask/Django, Node.js backends when `package.json` depends on express/koa/fastify/NestJS/Next.js, Go, PHP, Ruby, C#, frontend JS/TS). `sub_path` scopes a monorepo to one subfolder (code graph and file reads use that subtree; dependency scan still uses the whole repo) | |
| `list_repositories` | Loaded repositories | ✅ |
| `list_sink_paths` | Entry point → sink call paths (shortest per pair; riskiest categories first, then shortest) | ✅ |
| `list_entry_points` | HTTP entry points: Spring MVC, FastAPI routes (with router prefixes and `Depends(...)` dependencies), Flask/Django, Node.js (Express/Koa/Fastify mounts, NestJS, Next.js), Go (net/http, gin, echo, chi, gorilla/mux, fiber groups and mounts), PHP (Laravel, Symfony, Slim, CodeIgniter, plain scripts), Ruby (Rails routes, Sinatra), C# (ASP.NET Core controllers, Minimal APIs) with auth hints | ✅ |
| `list_sinks` | Sinks: SQL, COMMAND, PATH, DESERIALIZATION, SSRF, CODE_INJECTION, EXPRESSION_INJECTION, JNDI, OPEN_REDIRECT, XXE, XSS, WEAK_CRYPTO, WEAK_RANDOM, IDOR, and frontend JS/TS/Vue/HTML patterns marked `[프론트엔드]` (XSS sinks like `dangerouslySetInnerHTML`/`innerHTML`/`v-html`, `eval`, open redirects, tokens in `localStorage`, `postMessage` without origin checks, hardcoded keys with the value masked). Frontend sinks have no entry point path (Spring Data `findById` / `deleteById`-style access by id, a missing-owner-check candidate; owner-scoped queries like `findByIdAndUser` are excluded; also id-only repository queries such as `findByBuyerId` or a single-id `@Query`, MyBatis `@Mapper` methods taking one id, and `save` of a `@RequestBody` object) | ✅ |
| `check_dependencies` | Libraries in `pom.xml` / `build.gradle(.kts)` / `gradle/libs.versions.toml` / `gradle.lockfile` and npm's `package-lock.json` / `yarn.lock` / `pnpm-lock.yaml` / `package.json` with known vulnerabilities from [OSV](https://osv.dev) (CVE, severity, fixed version). Only coordinates and versions are sent. Each scan is saved with its commit and compared with the previous one (version changes, new and resolved vulnerabilities) | |
| `find_code_nodes` | Find classes, methods, entry points and sinks by name | ✅ |
| `get_callers` / `get_callees` | Who calls this / what this calls (interface → implementation included) | ✅ |
| `read_file` | Read a file with line numbers (400 lines per call) | ✅ |
| `grep_code` | Regex search (look for defenses). Searches `**.java` / `**.py` by default, depending on the repository | ✅ |
| `record_finding` | Record a vulnerability (file:line evidence required; pending verification). The analyzed commit is saved with it (Git URL commit, or the folder's `.git` HEAD), and reloading at another commit warns that old findings may be stale | |
| `submit_verdict` | Verdict for a finding: confirmed / rejected / uncertain. `verifier`: independent (a subagent that did not investigate) or self. Reasoning must cite a re-read `file:line` and say more than the finding; the report counts independent and self verdicts | |
| `list_findings` | Findings, ordered by verdict and severity | ✅ |
| `export_report` | Save a Markdown or SARIF 2.1.0 report | |
| `clear_findings` | Delete all findings of a repository | |

## Configuration

| Environment variable | Default | Description |
|---|---|---|
| `MCP_CODE_AGENT_HOME` | `~/.mcp-code-agent` | Where clones (`repos/`), findings (`findings/`), dependency scan history (`dependency-scans/`) and reports (`reports/`) go |
| `MCP_CODE_AGENT_GIT_HOSTS` | `github.com,gitlab.com,bitbucket.org` | Hosts allowed for cloning |
| `MCP_CODE_AGENT_OSV` | `on` | `off` stops `check_dependencies` from asking OSV (it then only lists libraries) |
| `MCP_CODE_AGENT_OSV_URL` | `https://api.osv.dev` | OSV API address |

## Security

- **Git clone**: https and allowed hosts only; hosts that resolve to private networks are refused (SSRF protection). Only the latest commit, no submodules; symlinks pointing outside the repository are removed. Size limit 500 MB.
- **File access**: `read_file`, `grep_code` and `record_finding` only touch files inside the loaded repository (`../` and symlinks are blocked).
- **No code execution**: target code is only read, never built or run.
- **Plugin**: like every Claude Code plugin, the MCP server runs with your user privileges. The bundled jars are listed in [server/THIRD-PARTY.md](server/THIRD-PARTY.md).

## Development

```bash
./gradlew test           # tests (no DB, network or API key)
./gradlew pluginServer   # rebuild server/lib for the plugin
./gradlew installDist    # launch scripts in build/install/cotcha-pocket/bin
```

When you change code, run `./gradlew pluginServer`, commit `server/lib`, and bump `version` in `.claude-plugin/plugin.json` so installed plugins update.

- `CodeAgentToolsTest`: each tool's output, input errors, finding storage and reports
- `McpProtocolTest`: starts the server as a separate process with the SDK's MCP client and calls tools and prompts over real stdio
- `BenchmarkTest`: the evaluation benchmarks' answer keys (Spring shop-app, Express node-shop, gin go-shop, Laravel php-shop, Rails ruby-shop, ASP.NET Core cs-shop) match the code graph (every vulnerability and trap is a sink)
- **Benchmark (evaluation harness)**: [`benchmark/`](benchmark/README.md) has a small Spring shop app (11 real vulnerabilities, 10 safe look-alikes) , an Express shop API (12 and 9) , a gin shop API (11 and 8) , a Laravel shop API (11 and 8) , a Rails shop API (11 and 7) and an ASP.NET Core shop API (11 and 8), each with an answer key kept outside the app folder. Audit it with the plugin, export SARIF, and `python benchmark/score.py` reports recall, precision, trap false positives and run-to-run consistency.

```
.claude-plugin/
├── plugin.json               plugin manifest + MCP server declaration
└── marketplace.json          makes this repository a plugin marketplace
skills/security-audit/        audit workflow skill
server/lib/                   prebuilt server and dependencies (./gradlew pluginServer)
benchmark/                    evaluation harness: shop-app, node-shop, go-shop, php-shop, ruby-shop, cs-shop (answer keys outside), score.py
src/main/java/com/codeagent/mcp/
├── McpCodeAgent.java         entry point: stdio MCP server, tool and prompt registration
├── Prompts.java              security_audit, verify_findings prompts and server instructions
├── codegraph/                code graph built by the shared engine cotcha-trail (com.codeagent.core)
│   └── CodeGraph.java        in-memory graph, path search (BFS), call queries
├── source/                   Git URL policy, shallow clone
├── workspace/                settings, loaded repositories
├── dependency/               build file parsing + OSV lookup, scan history and diff (same as cotcha-net dependency/)
├── findings/                 findings, JSON storage, reports
└── tools/                    MCP tool definitions, argument checks, file access
```

## Limitations

- Analyzes Java / Spring MVC and Python / FastAPI backends (Kotlin too: Kotlin Spring controllers and WebFlux functional routers in both languages are entry points, and calls between Java and Kotlin are linked), plus pattern-based checks on frontend JS/TS/Vue/HTML (no JS parser or call graph, so frontend sinks are candidates found line by line).
- Node.js backends (JavaScript and TypeScript) are parsed too: Express, Koa, Fastify, Hono and Restify routes with their mount prefixes, NestJS controllers and Next.js API routes, with middleware and `@UseGuards` as auth hints. Calls are followed through `require`/`import`, classes and NestJS constructor injection; receivers of unknown type (a DB pool, an Express response) are matched by method name (`query`, `findOne`, `sendFile`).
- Go backends are parsed too: net/http (Go 1.22 method patterns), gin, echo, chi, gorilla/mux and fiber routes with group and mount prefixes, including routers passed into functions; middleware is shown as auth hints. Calls follow Go's declared types (receivers, parameters, struct fields) and interface calls go to the implementing types.
- PHP backends are parsed too: Laravel route files (groups, prefixes, middleware, resources), Symfony `#[Route]`/`@Route`, Slim and CodeIgniter routers, and plain `.php` scripts that read `$_GET`/`$_POST`. Middleware, `IsGranted` and filters are shown as auth hints. Calls follow PHP's declared types (typed parameters and properties, promoted constructor properties) and interface calls go to the implementing classes.
- Ruby backends are parsed too: Rails `config/routes.rb` (resources, namespaces, member/collection routes) and Sinatra routes. Auth-related `before_action` filters, Devise `authenticate` and Sinatra `before` filters are shown as auth hints. Ruby has no declared types, so calls are followed through `X.new`, instance variables and class methods; model and unknown-receiver calls match by method name.
- C# backends are parsed too: ASP.NET Core controllers (attribute and conventional routing) and Minimal APIs with `MapGroup`. `[Authorize]`/`[AllowAnonymous]` and `RequireAuthorization()` are shown as auth hints. Calls follow C#'s declared types (fields, properties, primary-constructor parameters) and interface calls go to the implementing classes. Safe-by-default APIs (`FromSqlInterpolated`, `LocalRedirect`, `XmlDocument` without a resolver) are not sinks.
- Python has no type inference: calls on parameters of unknown type are not followed (SQL is still flagged when a built query string reaches an `execute`-like method). Flask and Django routes are detected too, with auth hints (`login_required`, `permission_classes`, …) per entry point, including Flask blueprints built inside functions (`create_app()`, `construct_blueprint(...)` factories, blueprints passed to a function that adds routes), Django URLs under a sub-path prefix (`path(settings.BASE_PATH, include(...))`), custom DRF routers and `ModelViewSet[Model]`, and FastAPI routers included through several levels (prefixes and `Depends` add up), mounted sub-apps, `APIRouter` subclasses, `add_api_route`, routers built and returned by a function, and handlers redefined under the same name. Python parsing uses native tree-sitter libraries, which are not available on Windows on ARM (Python files are skipped there).
- `check_dependencies` does not run the build, so transitive dependencies are checked only when a `gradle.lockfile` exists, and versions set only by a BOM are reported as unknown.
- The code graph is static analysis and can be wrong, which is why Claude must read the actual code before judging.
- The analyzed code is sent to Anthropic through your chat app. Do not analyze code that must not leave your machine.
- Meant for each person to use in their own chat app, not to be offered to others as a service.
- Claude Desktop chat cannot install it as a plugin (manual setup above).

## License

[Apache License 2.0](LICENSE)

---

<a id="한국어"></a>

# cotcha-pocket (한국어)

> **Cotcha(코챠)** = *"Caught ya!"*(잡았다!)를 귀엽게 줄인 말. 외부 입력이 코드에 들어온 곳부터 위험한 곳까지 따라가며 보안 버그를 잡아 유리병에 담는다.
> *Every bug ends up in the jar.* (잡은 버그는 전부 병 속으로)

| 레포 | 이름 뜻 | 역할 |
|---|---|---|
| [cotcha-trail](https://github.com/yeomyaloo/cotcha-trail) | 벌레가 지나간 발자국 | 공용 엔진: 코드를 파싱해 진입점 → 위험 지점 경로(호출 그래프)를 그린다 |
| [cotcha-net](https://github.com/yeomyaloo/cotcha-net) | 벌레 잡는 잠자리채 | 서버: Planner·Worker·Verifier 에이전트 팀이 코드를 훑고, 잡은 것을 다시 확인한다 (REST API, DB) |
| [cotcha-pocket (이 레포)](https://github.com/yeomyaloo/cotcha-pocket) | 주머니 속 채집통 | Claude Code 플러그인 / MCP 서버: 채팅에서 바로 분석한다 |
| [cotcha-jar](https://github.com/yeomyaloo/cotcha-jar) | 잡은 벌레를 모아 두는 유리병 | 웹 화면: 경로·발견·승인을 한눈에 본다 |
| [cotcha-pinch](https://github.com/yeomyaloo/cotcha-pinch) | 화면을 집는 손가락 제스처, 손가락으로 벌레를 집어 잡기 | 모바일: 안드로이드(곧 iOS) 앱용 Claude Code 플러그인 / MCP 서버 |

**채팅에서 쓰는 AI 코드 보안 분석 에이전트 (Claude Code 플러그인 + MCP 서버)**

Claude Code나 Claude Desktop에 연결하고 "이 저장소 보안 분석해줘"라고 하면 된다. Claude가 이 서버의 도구로 Java/Spring·Kotlin·Python(FastAPI·Flask·Django)·Node.js(Express·Koa·Fastify·NestJS·Next.js)·Go(net/http·gin·echo·chi·gorilla/mux·fiber)·PHP(Laravel·Symfony·Slim·CodeIgniter)·Ruby(Rails·Sinatra)·C#(ASP.NET Core) 코드의 **진입점 → 위험 지점** 경로를 따라가며 취약점을 찾고, 입장을 바꿔 다시 검증하고, 보고서를 만든다.

- **Claude Code에 로그인한 그대로 돈다.** Claude 구독(Pro, Max, Team 등)이든 API 키든 Claude Code가 쓰는 방식 그대로이고, 따로 설정할 API 키가 없다.
- **DB도 서버도 필요 없다.** Java만 있으면 된다. 코드 그래프는 메모리에, 발견은 JSON 파일에 둔다.
- [cotcha-net](https://github.com/yeomyaloo/cotcha-net)(Spring Boot 백엔드 + PostgreSQL + Anthropic API)와 같은 코드 그래프 엔진을 쓰는 **독립 버전**이다.

## 구조: Claude는 두뇌, MCP 서버는 손발

```
 ┌─────────── 채팅 앱 (Claude Code / Claude Desktop) ───────────┐
 │  Claude = 두뇌                                                │
 │  · 조사할 경로를 정하고, 계획을 보여준 뒤 사람 승인을 받는다   │
 │  · 취약한지 판단한다 (Worker 역할)                             │
 │  · 입장을 바꿔 다시 검증한다 (Verifier 역할)                   │
 └───────────────┬───────────────────────────────▲──────────────┘
                 │ 도구 호출 (MCP, 표준 입출력)    │ 결과 텍스트
 ┌───────────────▼───────────────────────────────┴──────────────┐
 │  cotcha-pocket = 손발                                       │
 │  · 코드 그래프: cotcha-trail 로 진입점·위험 지점·호출 관계   │
 │  · 파일 읽기·검색 (저장소 밖 접근 차단)                        │
 │  · 발견 기록·판정 저장 (~/.mcp-code-agent/findings/*.json)     │
 │  · 보고서 (Markdown, SARIF 2.1.0)                            │
 └──────────────────────────────────────────────────────────────┘
```

| | cotcha-net | cotcha-pocket |
|---|---|---|
| 두뇌(LLM) | 백엔드가 Anthropic API 호출 (API 키 필요) | 채팅 앱의 Claude (구독 또는 API 키로 로그인) |
| 반복 실행 | 백엔드 `AgentLoop` | 채팅 앱이 알아서 반복 |
| Planner / Worker / Verifier | 백엔드가 별도 에이전트로 실행 | 채팅의 Claude가 차례로 맡음 (Claude Code는 서브에이전트로 나눌 수 있음) |
| 사람 승인 | 선택(`requireApproval`). 웹 화면에서 승인(할 일 빼기)·거절할 때까지 `WAITING_APPROVAL`로 멈춤 | Claude가 채팅에 번호 붙인 계획을 보여주고 답을 기다림. 뺄 항목·더할 항목을 말하거나 거절하면 됨 |
| 저장 | PostgreSQL | 메모리 + JSON 파일 |
| 화면 | 웹 ([cotcha-jar](https://github.com/yeomyaloo/cotcha-jar)) | 채팅창 |

## 설치

**요구 사항: Java 17 이상**이 `PATH`에 있어야 한다 (`java -version`으로 확인).

### Claude Code 플러그인 (추천)

```bash
claude plugin marketplace add yeomyaloo/cotcha-pocket
claude plugin install cotcha@cotcha
```

Claude Code 대화 안에서는:

```
/plugin marketplace add yeomyaloo/cotcha-pocket
/plugin install cotcha@cotcha
```

새 대화를 열면(또는 `/reload-plugins`) 바로 쓸 수 있다. 플러그인에 들어 있는 것:

- **`cotcha` MCP 서버**와 도구 16개. `server/lib`에 미리 빌드돼 있어서 빌드할 필요가 없다.
- **`security-audit` 스킬**: 계획 → 조사 → 검증 → 보고 순서로 분석을 이끈다.

**서버를 직접 띄울 필요가 없다.** 대화를 시작하면 Claude Code가 MCP 서버(작은 Java 프로그램)를 백그라운드에서 알아서 실행하고, 대화가 끝나면 같이 끈다.

연결을 확인하려면 Claude Code 안에서 `/mcp`를 입력한다. `plugin:cotcha:cotcha`가 연결됨으로 보이면 정상이다. 실패로 나오면 대개 `java`를 못 찾은 것이다. Java 17 이상을 설치하고, 새 터미널에서 `java -version`이 되는지 확인한 뒤 Claude Code를 다시 켠다.

나중에 업데이트할 때는 마켓플레이스를 먼저 새로 받은 뒤(안 그러면 예전 사본과 비교해서 새 버전이 없다고 나온다) 업데이트하고 Claude Code를 다시 켠다.

```bash
claude plugin marketplace update cotcha
claude plugin update cotcha@cotcha
```

> 웹 화면으로 쓰고 싶다면 설치 방식이 다르다. 진짜 서버(PostgreSQL + 백엔드 + 웹 화면)를 `docker compose up`으로 띄우고, Anthropic API 키가 필요하다. [cotcha-net](https://github.com/yeomyaloo/cotcha-net#docker로-한-번에-실행-추천) 참고.

### Claude Desktop (직접 설정)

Claude Desktop 채팅은 플러그인의 로컬 MCP 서버를 읽지 않아서 직접 등록해야 한다. 이 저장소를 클론한 뒤 설정 → 개발자 → 설정 편집에서 `claude_desktop_config.json`에 아래를 추가하고 앱을 다시 켠다.

```json
{
  "mcpServers": {
    "cotcha": {
      "command": "java",
      "args": ["-Dfile.encoding=UTF-8", "-cp", "C:/path/to/cotcha-pocket/server/lib/*", "com.codeagent.mcp.McpCodeAgent"]
    }
  }
}
```

### 플러그인 없이 Claude Code에 연결 (직접 설정)

```bash
claude mcp add cotcha --scope user -- java -Dfile.encoding=UTF-8 -cp "C:/path/to/cotcha-pocket/server/lib/*" com.codeagent.mcp.McpCodeAgent
```

## 사용법

채팅으로 말하면 된다.

```
https://github.com/spring-projects/spring-petclinic 저장소 보안 분석해줘
```

```
C:/work/my-api 폴더에서 SQL 인젝션만 찾아줘
```

코드를 읽기 전에 Claude가 계획(조사할 경로·엔드포인트 번호 목록)을 보여주고 승인을 기다린다. "ㅇㅋ", "3번이랑 5번은 빼줘", "관리자 API도 봐줘", "그만" 처럼 답하면 된다. 묻지 않고 바로 하길 원하면 요청할 때 말한다("…, 계획 확인 없이 바로 해줘").

플러그인을 쓰면 이런 요청에 `security-audit` 스킬이 알아서 붙는다. 직접 부르려면 `/cotcha:security-audit`. MCP 서버에도 프롬프트 두 개가 있다: `security_audit`(target, max_paths), `verify_findings`(repo).

### 결과 예시

테스트용 취약 앱(`src/test/resources/fixtures/vulnerable-app`)을 Claude Code(`claude -p`)에서 이 MCP 서버로 실제 분석한 보고서다(27턴, 약 1분 소요).

- Claude가 진입점 → 위험 지점 경로와, 진입점에서 닿지 않는 위험 지점까지 조사해 발견 5건을 기록했다.
- 그다음 입장을 바꿔 다시 검증했다.
  - **확정 2**: SQL 인젝션, 명령 인자 주입
  - **판단 불가 1**: 경로 조작. 막을 수 있는지가 저장소 밖 서버 설정에 달려 있다.
  - **기각 2**: 아무 곳에서도 호출되지 않는 코드다.

![보고서 예시](docs/images/report-summary.png)

전체 보고서: [Markdown](docs/examples/vulnerable-app-report.md) · [이미지](docs/images/report-example.png)

## 도구

도구를 부르기 전에 인자를 스키마와 맞춰 본다. 모르는 인자는 조용히 무시하지 않고 오류로 알리고, 고칠 점을 한 번에 보여준다: 비슷한 이름 제안(`reason` → "`reasoning` 을 말한 건가요?"), 빠진 필수 인자, 허용하는 값, `evidence` 항목 안의 필드, 이 도구의 인자 목록과 항목 예시.

| 도구 | 하는 일 | 읽기 전용 |
|---|---|---|
| `load_repository` | 폴더 경로 또는 공개 Git https 주소(얕은 클론)로 저장소를 불러와 코드 그래프를 만든다. 언어는 확장자로 판별한다(Java/Spring, Kotlin, Python FastAPI·Flask·Django, `package.json` 이 express·koa·fastify·NestJS·Next.js 에 의존하면 Node.js 백엔드, Go, PHP, Ruby, C#, 프론트엔드 JS/TS). `sub_path` 로 모노레포의 하위 폴더만 본다(코드 그래프·파일 읽기는 그 하위트리, 라이브러리 검사는 저장소 전체) | |
| `list_repositories` | 불러온 저장소 목록 | ✅ |
| `list_sink_paths` | 진입점 → 위험 지점 호출 경로 (쌍마다 가장 짧은 경로, 위험한 분류부터, 같은 분류면 짧은 순) | ✅ |
| `list_entry_points` | HTTP 진입점: Spring MVC, FastAPI 라우트(라우터 prefix, `Depends(...)` 의존 함수 포함), Flask·Django, Node.js(Express·Koa·Fastify 마운트, NestJS, Next.js), Go(net/http·gin·echo·chi·gorilla/mux·fiber 그룹·마운트), PHP(Laravel·Symfony·Slim·CodeIgniter·순수 스크립트), Ruby(Rails 라우트·Sinatra), C#(ASP.NET Core 컨트롤러·Minimal API)와 인증 단서 | ✅ |
| `list_sinks` | 위험 지점 (SQL, COMMAND, PATH, DESERIALIZATION, SSRF, CODE_INJECTION, EXPRESSION_INJECTION, JNDI, OPEN_REDIRECT, XXE, XSS, WEAK_CRYPTO, WEAK_RANDOM, `[프론트엔드]`로 표시되는 프론트엔드 JS/TS/Vue/HTML 패턴(`dangerouslySetInnerHTML`·`innerHTML`·`v-html` 같은 XSS, `eval`, 오픈 리다이렉트, `localStorage` 토큰 저장, 출처 확인 없는 `postMessage`, 값을 가린 하드코딩 키. 진입점 경로는 없음), IDOR: Spring Data 저장소의 `findById`·`deleteById` 등 id 접근, 소유자 확인 누락 후보. `findByIdAndUser`처럼 주인 조건이 붙은 쿼리는 제외. 그 밖에 `findByBuyerId`처럼 식별자 하나로만 찾는 저장소 쿼리·id 하나만 받는 `@Query`, id 하나만 받는 MyBatis `@Mapper` 메서드, `@RequestBody` 객체를 그대로 넘기는 `save`도 잡음) | ✅ |
| `check_dependencies` | `pom.xml`·`build.gradle(.kts)`·`gradle/libs.versions.toml`·`gradle.lockfile`과 npm의 `package-lock.json`·`yarn.lock`·`pnpm-lock.yaml`·`package.json`의 라이브러리 중 [OSV](https://osv.dev)에 알려진 취약점이 있는 것(CVE, 심각도, 고친 버전). 라이브러리 좌표와 버전만 보낸다. 검사마다 커밋과 함께 기록하고 지난 검사와 비교한다(버전 변경, 새 취약점, 해결된 취약점) | |
| `find_code_nodes` | 이름으로 클래스·메서드·진입점·위험 지점 찾기 | ✅ |
| `get_callers` / `get_callees` | 호출하는 쪽 / 호출되는 쪽 (인터페이스 → 구현 포함) | ✅ |
| `read_file` | 줄 번호를 붙여 파일 읽기 (한 번에 400줄) | ✅ |
| `grep_code` | 정규식으로 코드 검색 (방어 장치 찾기). 기본 대상은 저장소 언어에 따라 `**.java` / `**.py` | ✅ |
| `record_finding` | 취약점 기록 (근거 코드 위치 필수, 검증 대기 상태). 분석한 커밋(Git 주소의 커밋 또는 폴더의 `.git` HEAD)이 함께 저장되고, 다른 커밋으로 다시 불러오면 예전 발견일 수 있다고 알려준다 | |
| `submit_verdict` | 발견 판정: confirmed / rejected / uncertain. `verifier`: independent(조사하지 않은 서브에이전트) 또는 self. 근거에는 다시 읽은 `파일:줄`과 발견에 없던 확인 내용이 있어야 하고, 보고서에 독립·자체 검증 수가 나온다 | |
| `list_findings` | 발견 목록 (판정·심각도 순) | ✅ |
| `export_report` | Markdown 또는 SARIF 2.1.0 보고서 저장 | |
| `clear_findings` | 저장소의 발견 모두 지우기 | |

## 설정

| 환경 변수 | 기본값 | 설명 |
|---|---|---|
| `MCP_CODE_AGENT_HOME` | `~/.mcp-code-agent` | 클론(`repos/`), 발견(`findings/`), 라이브러리 검사 기록(`dependency-scans/`), 보고서(`reports/`)를 두는 폴더 |
| `MCP_CODE_AGENT_GIT_HOSTS` | `github.com,gitlab.com,bitbucket.org` | 클론을 허용하는 호스트 |
| `MCP_CODE_AGENT_OSV` | `on` | `off`면 `check_dependencies`가 OSV에 묻지 않는다 (라이브러리 목록만 보여줌) |
| `MCP_CODE_AGENT_OSV_URL` | `https://api.osv.dev` | OSV API 주소 |

## 보안

- **Git 클론**: https와 허용 호스트만 받고, 내부망 주소로 연결되는 호스트는 막는다(SSRF 방지). 최신 커밋 하나만 받고, 서브모듈은 받지 않으며, 저장소 밖을 가리키는 심볼릭 링크는 지운다. 크기 상한은 500MB다.
- **파일 접근**: `read_file`, `grep_code`, `record_finding`은 불러온 저장소 안의 파일만 다룬다(`../`, 심볼릭 링크 차단).
- **코드 실행 없음**: 분석 대상 코드는 읽기만 하고, 빌드하거나 실행하지 않는다.
- **플러그인**: 다른 Claude Code 플러그인처럼 MCP 서버는 사용자 권한으로 돈다. 함께 배포하는 jar 목록은 [server/THIRD-PARTY.md](server/THIRD-PARTY.md).

## 개발

```bash
./gradlew test           # 테스트 (DB·네트워크·API 키 불필요)
./gradlew pluginServer   # 플러그인용 server/lib 다시 만들기
./gradlew installDist    # build/install/cotcha-pocket/bin 실행 스크립트
```

코드를 바꾸면 `./gradlew pluginServer`로 `server/lib`를 다시 만들어 커밋하고, 설치한 사람들이 업데이트받도록 `.claude-plugin/plugin.json`의 `version`을 올린다.

- `CodeAgentToolsTest`: 도구마다 결과와 입력 오류 처리, 발견 저장과 보고서
- `McpProtocolTest`: SDK의 MCP 클라이언트로 서버를 별도 프로세스로 띄워, 실제 stdio 프로토콜로 도구와 프롬프트를 호출한다
- `BenchmarkTest`: 평가 벤치마크의 정답이 코드 그래프와 맞는지 (취약점과 함정이 모두 위험 지점인지)
- **벤치마크 (평가 하네스)**: [`benchmark/`](benchmark/README.md)에 작은 Spring 쇼핑몰(진짜 취약점 11개, 안전한 함정 10개), Express 쇼핑몰 API(12개, 9개), gin 쇼핑몰 API(11개, 8개), Laravel 쇼핑몰 API(11개, 8개), Rails 쇼핑몰 API(11개, 7개), ASP.NET Core 쇼핑몰 API(11개, 8개)가 있고, 정답 파일은 각각 앱 폴더 밖에 둔다. 플러그인으로 분석하고 SARIF 로 내보내면 `python benchmark/score.py` 가 재현율, 정밀도, 함정 오탐, 실행 간 일관성을 알려준다.

```
.claude-plugin/
├── plugin.json               플러그인 정보 + MCP 서버 선언
└── marketplace.json          이 저장소를 플러그인 마켓플레이스로 만듦
skills/security-audit/        분석 순서 스킬
server/lib/                   미리 빌드한 서버와 의존 라이브러리 (./gradlew pluginServer)
benchmark/                    평가 하네스: shop-app, node-shop, go-shop, php-shop, ruby-shop, cs-shop(정답은 밖에), score.py
src/main/java/com/codeagent/mcp/
├── McpCodeAgent.java         진입점. stdio MCP 서버, 도구·프롬프트 등록
├── Prompts.java              security_audit, verify_findings 프롬프트와 서버 안내문
├── codegraph/                공용 엔진 cotcha-trail(com.codeagent.core)가 만든 코드 그래프
│   └── CodeGraph.java        메모리 그래프, 경로 탐색(BFS), 호출 관계 조회
├── source/                   Git 주소 검사, 얕은 클론
├── workspace/                설정, 불러온 저장소
├── dependency/               빌드 파일 읽기 + OSV 조회, 검사 기록과 비교 (cotcha-net 의 dependency/ 와 같음)
├── findings/                 발견, JSON 저장, 보고서
└── tools/                    MCP 도구 정의, 인자 검사, 파일 접근
```

## 한계

- Java/Spring MVC 와 Python/FastAPI 백엔드를 분석하고(Kotlin 도 본다. Kotlin 으로 쓴 Spring 컨트롤러와 두 언어의 WebFlux 함수형 라우터도 진입점이고, Java ↔ Kotlin 호출을 잇는다), 프론트엔드 JS/TS/Vue/HTML은 패턴으로만 점검한다(JS 파서·호출 그래프가 없어서 줄 단위로 찾은 후보다).
- Node.js 백엔드(JavaScript·TypeScript)도 파싱한다: Express·Koa·Fastify·Hono·Restify 라우트와 마운트 경로, NestJS 컨트롤러, Next.js API 라우트. 미들웨어와 `@UseGuards` 는 인증 단서로 보여준다. 호출은 `require`·`import`·클래스·NestJS 생성자 주입으로 따라가고, 타입을 모르는 받는 쪽(DB 풀, Express 응답)은 메서드 이름(`query`, `findOne`, `sendFile`)으로 맞춘다.
- Go 백엔드도 파싱한다: net/http(Go 1.22 메서드 패턴), gin, echo, chi, gorilla/mux, fiber 라우트와 그룹·마운트 경로, 함수로 넘긴 라우터까지. 미들웨어는 인증 단서로 보여준다. 호출은 Go 에 적힌 타입(리시버, 파라미터, 구조체 필드)으로 따라가고, 인터페이스 호출은 그것을 채우는 타입으로 잇는다.
- PHP 백엔드도 파싱한다: Laravel 라우트 파일(group·prefix·middleware·resource), Symfony `#[Route]`·`@Route`, Slim·CodeIgniter 라우터, `$_GET`·`$_POST` 를 읽는 순수 `.php` 스크립트. 미들웨어·`IsGranted`·필터는 인증 단서로 보여준다. 호출은 PHP 에 적힌 타입(타입 있는 파라미터·프로퍼티, 생성자 승격 프로퍼티)으로 따라가고, 인터페이스 호출은 구현 클래스로 잇는다.
- Ruby 백엔드도 파싱한다: Rails `config/routes.rb`(resources·namespace·member/collection 라우트)와 Sinatra 라우트. 인증 관련 `before_action`, Devise `authenticate`, Sinatra `before` 필터는 인증 단서로 보여준다. Ruby 는 타입을 적지 않아서 `X.new`·인스턴스 변수·클래스 메서드로 호출을 따라가고, 모델과 받는 쪽을 모르는 호출은 메서드 이름으로 맞춘다.
- C# 백엔드도 파싱한다: ASP.NET Core 컨트롤러(특성·기본 규칙 라우팅)와 `MapGroup` 을 쓴 Minimal API. `[Authorize]`·`[AllowAnonymous]`·`RequireAuthorization()` 은 인증 단서로 보여준다. 호출은 C# 에 적힌 타입(필드, 속성, 기본 생성자 파라미터)으로 따라가고, 인터페이스 호출은 구현 클래스로 잇는다. 기본으로 안전한 API(`FromSqlInterpolated`, `LocalRedirect`, 리졸버 없는 `XmlDocument`)는 위험 지점이 아니다.
- Python 은 타입 추론을 하지 않아서 타입을 모르는 파라미터의 메서드 호출은 따라가지 않는다(조립한 쿼리 문자열이 `execute` 류에 닿으면 SQL 로는 잡는다). Flask·Django 라우트도 찾고, 진입점마다 인증 단서(`login_required`, `permission_classes` 등)를 보여준다. 함수 안에서 만든 Flask 블루프린트(`create_app()`, `construct_blueprint(...)` 팩터리, 라우트를 다는 함수에 인자로 넘긴 블루프린트), 하위 경로 접두사 아래의 Django URL(`path(settings.BASE_PATH, include(...))`), 커스텀 DRF 라우터와 `ModelViewSet[Model]`, 여러 단계로 include 한 FastAPI 라우터(접두사와 `Depends` 가 쌓인다)·mount 한 하위 앱·`APIRouter` 하위 클래스·`add_api_route`·함수가 만들어 돌려준 라우터·같은 이름으로 다시 정의한 핸들러도 찾는다. Python 파싱은 tree-sitter 네이티브 라이브러리를 쓰는데 Windows ARM 용이 없어서 그 환경에서는 파이썬 파일을 건너뛴다.
- `check_dependencies`는 빌드를 실행하지 않으므로 전이 의존성은 `gradle.lockfile`이 있을 때만 검사되고, BOM으로만 버전이 정해진 라이브러리는 버전 모름으로 나온다.
- 코드 그래프는 정적 분석이라 틀릴 수 있다. 그래서 판단은 반드시 Claude가 실제 코드를 읽고 내리게 되어 있다.
- 분석하는 코드는 채팅 앱을 통해 Anthropic으로 전송된다. 외부로 보내면 안 되는 코드는 분석하지 말 것.
- 각자 자기 채팅 앱에 연결해 쓰는 용도다. 다른 사람에게 서비스로 제공하는 용도가 아니다.
- Claude Desktop 채팅에는 플러그인으로 설치할 수 없다 (위의 직접 설정을 쓴다).

## 라이선스

[Apache License 2.0](LICENSE)
