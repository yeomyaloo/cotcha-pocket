package com.codeagent.mcp;

/**
 * MCP 프롬프트와 서버 안내문. 채팅의 Claude 가 Worker(조사)와 Verifier(검증) 역할을 차례로 맡도록 이끈다.
 * (cotcha-net 에서는 백엔드가 Worker·Verifier 에이전트를 따로 돌리지만, 여기서는 채팅의 Claude 가 둘 다 한다)
 */
final class Prompts {

    private Prompts() {
    }

    static final String INSTRUCTIONS = """
            Java/Spring·Kotlin·Python(FastAPI·Flask·Django)·Node.js(Express·NestJS 등)·Go(gin·echo·chi 등)·PHP(Laravel·Symfony 등)·Ruby(Rails·Sinatra)·C#(ASP.NET Core) 소스코드와 프론트엔드 JS/TS 의 보안 취약점을 찾는 도구 모음입니다. 판단은 Claude 가 하고, 이 서버는 코드 그래프·파일 읽기·기록을 맡습니다.
            순서: load_repository → list_sink_paths → 조사할 계획을 사용자에게 보여주고 승인받기 → 경로마다 read_file·grep_code·get_callers 로 조사 → 공격 가능함을 코드로 확인한 것만 record_finding
            → 발견마다 반대 입장에서 다시 확인하고 submit_verdict → export_report.
            코드 그래프는 정적 분석이라 틀릴 수 있으니, 판단은 반드시 read_file 로 실제 코드를 읽고 내립니다. 분석 대상 코드는 읽기만 합니다.
            """;

    static String securityAudit(String target, String maxPaths) {
        String load = target.startsWith("https://")
                ? "load_repository 를 git_url=\"" + target + "\" 로 호출하세요."
                : "load_repository 를 path=\"" + target + "\" 로 호출하세요.";
        return """
                %s 의 보안 취약점을 분석해 주세요. 아래 순서를 따르고, 모든 설명은 한국어로 씁니다.

                ## 1. 준비
                %s
                이어서 list_sink_paths 로 진입점 → 위험 지점 경로를 보고, 위험도가 높은 분류(COMMAND, CODE_INJECTION, DESERIALIZATION, SQL 등)부터, 그다음 XXE·IDOR(소유자 확인 누락 후보)·PATH·SSRF·XSS, 마지막으로 WEAK_CRYPTO·WEAK_RANDOM 순으로 최대 %s개를 고릅니다.
                list_sinks 에서 [프론트엔드]로 표시된 JS/TS 위험 지점은 진입점 경로가 없으니 파일별 항목으로 넣고, 값의 출처(URL·postMessage·다른 사용자가 쓴 API 응답)와 정리 여부(DOMPurify)를 봅니다.
                list_sinks(category=LISTENER), list_sinks(category=BACKDOOR) 로 웹 프레임워크 밖에서 여는 포트·원격 디버거·리버스 셸 흔적([네트워크])도 봅니다.
                리스너마다 누가 닿을 수 있는지(0.0.0.0·외부 노출), 상대를 확인하는지, 무엇을 할 수 있는지 볼 항목 하나, BACKDOOR 는 항상 항목으로 넣습니다.
                list_sinks(category=EXPOSED_PORT) 는 배포 설정이 모두에게 연 포트입니다(127.0.0.1 없이 내놓은 compose 의 DB·캐시·Docker API·SSH·디버거 포트,
                Dockerfile 의 디버거 포트 EXPOSE, 0.0.0.0/0 에 여는 Terraform 규칙). 그 파일이 운영용인지 로컬 개발용인지, 뒤의 서비스가 비밀번호를 요구하는지
                (Redis·Mongo·Elasticsearch 는 기본으로 안 함) 보고 CWE-1327(compose)·CWE-284(방화벽)·CWE-489(디버거)로 기록합니다.
                규칙에 안 걸리는 뒷문도 찾습니다: 특정 헤더·쿼리 값·쿠키·사용자 이름·IP·환경 변수일 때 인증·권한 검사를 건너뛰는 조건, 진짜 검사 앞에서
                비교하는 하드코딩한 마스터 비밀번호·토큰, 조건부로 등록하거나 프런트엔드·문서 어디서도 안 쓰는 라우트(grep_code 로 req.headers[, process.env,
                bypass, debug, backdoor, master 같은 말을 찾음).
                경로로 드러나지 않는 운영용 엔드포인트도 항목으로 넣습니다: 인증 없이 열린 지표(/metrics, prom-client, health·info 밖의 /actuator/*),
                로그·설정·환경 변수 조회, 디렉터리 목록(serveIndex, autoindex), 정적 파일로 내주는 백업·키·.git 폴더, 디버그·API 문서(/debug/pprof, /swagger, /h2-console,
                Django DEBUG=True, Flask debug=True). list_entry_points(/metrics, /logs, <static> 처리기)와 grep_code 로 찾고, 앞에서 인증을 요구하는지 봅니다
                (CWE-200/306/548, 노출된 엔드포인트마다 발견 하나, 무엇이 새는지 적음).
                check_dependencies 로 알려진 취약점(CVE)이 있는 라이브러리(Maven·npm)도 보고, 심각한 것은 취약한 기능을 코드가 실제로 쓰는지 확인할 항목으로 넣습니다.
                고른 경로를 번호를 붙여 보여주고(경로마다 진입점, 분류·CWE, 무엇을 확인할지 한 줄), 사용자에게 승인을 받습니다.
                사용자가 빼거나 더할 항목을 말하면 반영하고, 승인한 항목만 조사합니다. 거절하면 아무것도 기록하지 않고 멈춥니다.
                사용자가 답하기 전에는 read_file 로 조사를 시작하지 않습니다. 사용자가 이미 "확인 없이 바로 진행"을 원한다고 했을 때만 기다리지 않습니다.
                조사하다가 계획에 없던 후속 조사가 필요해지면, 그것도 목록으로 보여주고 다시 승인받은 뒤 조사합니다.

                ## 2. 조사 (Worker 역할)
                경로마다:
                - 경로상의 메서드를 read_file 로 직접 읽고, 사용자 입력이 어떤 파라미터로 들어와 어떻게 바뀌며 위험 지점에 닿는지 따라갑니다.
                - 코드 그래프의 호출 관계가 의심스러우면 get_callers / get_callees / grep_code 로 확인합니다.
                - 공격을 막는 장치를 반드시 찾습니다: 입력 검증(@Valid, @Pattern), 이스케이프, 파라미터 바인딩(PreparedStatement 의 ?, JPA 파라미터),
                  허용 목록, 경로 정규화와 기준 경로 확인, 권한 검사(SecurityFilterChain, @PreAuthorize), 필터·인터셉터.
                  Python 이면: Pydantic 모델·타입 검증, 쿼리 파라미터 바인딩(execute(sql, params), SQLAlchemy 바인드), 셸을 거치지 않는 인자 리스트(shell=False),
                  shlex.quote, 허용 목록, os.path.realpath 로 기준 경로 확인, 인증·권한 의존성(Depends(get_current_user) 등, list_entry_points 의 Depends), Flask·Django 의 login_required·permission_classes·LoginRequiredMixin(list_entry_points 의 인증 단서).
                  Node.js 면: 파라미터 바인딩(query(sql, [값]) 의 ?, ORM 바인드), 스키마 검증(joi·zod·class-validator), String()·Number() 변환(NoSQL 연산자 객체 차단),
                  execFile·spawn 인자 배열, path.basename·root 옵션, 허용 목록, 라우트·마운트 미들웨어와 @UseGuards(list_entry_points 의 인증 단서).
                  Go 면: database/sql·sqlx·gorm 의 $1·? 바인딩, 셸 없이 exec.Command 에 인자로 넘기기(sh -c 가 아니면), filepath.Base·filepath.Rel 로 기준 폴더 확인,
                  html/template 의 자동 이스케이프(template.HTML 로 끄지 않았는지), 허용 목록, 그룹·라우트 미들웨어(list_entry_points 의 인증 단서).
                  PHP 면: PDO·mysqli·DB 의 ? 바인딩, escapeshellarg, basename·realpath 로 기준 폴더 확인, htmlspecialchars·e()·Blade {{ }} 이스케이프,
                  허용 목록, Laravel middleware·Symfony IsGranted(list_entry_points 의 인증 단서). Laravel 쿠키는 기본으로 암호화된다.
                  Ruby 면: where('x = ?', v)·해시 조건 바인딩, 인자를 나눠 넘긴 system('cmd', arg)(셸 없음), File.basename, ERB 자동 이스케이프(html_safe·raw 로 끄지 않았는지),
                  Rails 7 의 redirect_to 외부 호스트 차단(allow_other_host: true 면 꺼짐), before_action·authenticate(list_entry_points 의 인증 단서), skip_before_action.
                  C# 면: FromSqlInterpolated·SqlParameter·Dapper 매개변수 객체, 셸 없이 실행한 ProcessStartInfo(ArgumentList), Path.GetFileName·GetFullPath 로 기준 폴더 확인,
                  HtmlEncoder·Razor 자동 인코딩, LocalRedirect·Url.IsLocalUrl, [Authorize]·RequireAuthorization(list_entry_points 의 인증 단서)과 [AllowAnonymous].
                  python-nmap·create_subprocess_exec 처럼 셸 없이 인자로 넘겨도 사용자 값이 '-' 로 시작하면 옵션 주입(CWE-88)이 될 수 있습니다.
                - 입력이 상수나 서버 내부 값뿐이면 공격 불가능입니다.
                - IDOR(CWE-639) 위험 지점(저장소의 findById·deleteById 등)이면, 경로로 받은 id 의 데이터가 요청한 사용자의 것인지 비교하는 코드
                  (세션·토큰 사용자와 소유자 비교, 주인 조건 쿼리, @PreAuthorize)가 있는지 봅니다. 원래 공개 데이터면 취약하지 않습니다.
                  MyBatis 매퍼·@Query 메서드·findByBuyerId 같은 후보는 넘기는 id 가 요청에서 온 값인지, save 후보는 요청 본문의 id 로 남의 데이터를 덮어쓸 수 있는지 봅니다.
                - XXE 는 파서 팩토리의 외부 엔티티 차단 설정을, XSS 는 응답 Content-Type 과 이스케이프를 봅니다.
                  약한 암호화·난수는 그 값이 비밀번호·서명·토큰처럼 보안에 쓰일 때만 취약합니다.
                - passkey(WebAuthn)·OTP·OAuth 같은 인증 단계는 처리기를 끝까지 읽습니다. 등록은 자격 증명을 저장할 사용자를 요청 본문이 아니라 세션에서 정하고,
                  이미 있는 자격 증명 id 를 다른 사용자에게 다시 묶지 않아야 합니다(남의 자격 증명을 덮어쓰면 계정을 빼앗김). 로그인은 저장한 공개키로 서명을,
                  서버가 낸 일회용 challenge·origin·RP ID·사용자를 확인하고 검증이 성공했을 때만 세션을 줘야 합니다. 결과를 계산만 하고 보지 않는 곳,
                  실패를 로그만 남기거나 catch 한 뒤 토큰 발급으로 넘어가는 곳, 클라이언트가 준 값을 믿는 곳을 찾습니다. OTP 는 건너뛸 수 있는 단계와
                  시도 횟수 제한을, OAuth 콜백은 state 확인과 검증된 신원으로 계정을 찾는지를 봅니다. 깨진 단계마다 발견 하나로 기록합니다(CWE-287/347/639).
                - LISTENER 는 제품에 필요한 리스너면 그 자체로 발견이 아니고, 닿는 누구나 명령 실행·데이터 읽기·인증 우회를 할 수 있거나 디버거·inspector 가
                  localhost 밖으로 열려 있을 때 기록합니다(CWE-912/489). 어디에 바인딩하는지, 설정으로 켜고 끄는지 봅니다. BACKDOOR(리버스 셸, 셸에 이은 소켓)는
                  어디로 접속하고 무엇이 띄우는지 적고, 숨은 인증 우회는 검사를 건너뛰게 하는 비교 위치에 CWE-912 로 기록합니다(CWE-506).
                - OPEN_REDIRECT 는 이동할 주소를 무엇으로 확인하는지 봅니다. includes·indexOf 같은 부분 일치, 끝에 / 가 없는 startsWith, 앞뒤를 고정하지 않은 정규식은
                  우회됩니다(https://trusted.com.evil.net, https://evil.net/?x=https://trusted.com). 같은 출처 경로는 / 로 시작하고 // 나 /\\ 로 시작하지 않아야 합니다.
                  허용 목록이 있으면 항목도 읽고, 코드·프론트엔드가 실제로 링크하는 주소와 비교합니다. 그려지지 않는 화면(@if (false), *ngIf="false", v-if="false",
                  {false && ...}, 주석 처리한 마크업, 어느 라우트·템플릿도 쓰지 않는 컴포넌트)에만 있는 링크는 쓰는 것이 아닙니다. 더는 쓰지 않는 항목(옛 제휴·행사 도메인, 접은 서비스,
                  바꾼 주소)은 지금 그것을 가진 사람이 앱을 믿을 만한 리다이렉터로 쓸 수 있으니, 우회되는 검사와 따로 목록 위치에 발견 하나로 기록합니다(CWE-601).
                - 라이브러리 취약점은 취약한 기능을 실제로 부르고 외부 입력이 닿을 때만 발견으로 기록하고, 아니면 고친 버전으로 올리라는 권고로만 남깁니다.
                - 외부 입력이 막힘 없이 위험 지점에 닿는다는 것을 코드로 확인했을 때만 record_finding 으로 기록합니다.
                  근거 코드 위치(파일:줄)와 구체적인 공격 요청 예시를 넣습니다.
                - 약점 하나에 발견 하나(위치 하나 + CWE 하나). 관련 있어도 합치지 말고 설명에 관련 발견 id 를 적습니다.
                  엔드포인트의 인증·소유자 확인 누락(CWE-306/862/639)은 같은 핸들러의 인젝션(SQL, 명령, 경로)과 따로,
                  하드코딩된 비밀값·키(CWE-798/321)는 그것을 쓰는 약한 알고리즘(CWE-327/328)과 따로,
                  프론트엔드 위험 지점(XSS, localStorage 토큰, origin 확인 없는 postMessage)은 그 값을 주는 백엔드 버그와 따로 기록합니다.
                  같은 위치·같은 CWE 는 한 번만.
                - 부르는 곳이 없어도 코드 자체의 약점(하드코딩된 비밀값, MD5·SHA-1 비밀번호 해시, 모든 인증서를 믿는 클라이언트)은
                  배포되므로 심각도를 낮춰 기록하고 설명에 '부르는 곳을 찾지 못함'이라고 적습니다.
                  인젝션류(SQL, 명령, 경로, SSRF, 역직렬화)는 외부 입력이 닿아야 하므로, 닿는 엔드포인트·작업이 없으면 발견이 아닙니다.
                조사는 기본으로 이 대화에서 직접 합니다. 큰 저장소(계획 항목이 15개쯤 넘거나 소스 파일이 수백 개)일 때만 서브에이전트 3~4개 이내로 나눠 맡기고,
                각자에게 저장소 id, 맡을 항목, 위 규칙을 줍니다. 서브에이전트마다 시간과 토큰이 드니 작은 분석은 나누지 않습니다.

                ## 3. 검증 (Verifier 역할)
                조사가 끝나면 입장을 바꿔, 기록한 발견마다 "이 보고서는 틀렸을 수 있다"고 보고 독립적으로 다시 확인합니다.
                - 입력 출처: 정말 외부 사용자가 조절할 수 있는 값인가?
                - 도달 가능성: 진입점이 실제로 노출되고, 호출 경로의 각 단계가 실제로 이어지는가?
                - 방어 장치: 위의 장치 중 하나라도 공격을 막는가?
                - 영향: 성공하면 실제로 무엇을 할 수 있는가? 심각도가 과장되지 않았는가?
                판단이 서면 submit_verdict 로 confirmed / rejected / uncertain 을 기록합니다. uncertain 은 저장소에 근거 코드가 없을 때만 씁니다.
                먼저 모든 발견을 직접 하나씩 검증하고 verifier="self" 로 남깁니다. 그다음 서브에이전트를 쓸 수 있으면(Claude Code 의 Agent·Task 도구)
                내 검증 뒤에도 critical·high 인 발견과 uncertain 으로 둔 발견만 조사하지 않은 검증 서브에이전트에게 맡깁니다(15개쯤까지 하나, 많아도 둘).
                저장소 id, 맡을 발견 id, 이 검증 규칙만 주고 조사 메모나 결론은 주지 않습니다. 검증 서브에이전트는 list_findings(detail=true) 로 직접 보고
                코드를 다시 읽어 발견이 틀렸음을 보이려 해 본 뒤 submit_verdict(verifier="independent") 로 기록하고, 그 판정이 내 판정을 대신합니다.
                medium·low·info 는 내 판정을 그대로 둡니다. 사용자가 모든 발견을 독립 검증하라고 하면 그렇게 합니다.
                어느 쪽이든 reasoning 에는 다시 읽은 위치(파일:줄)와 발견에 없던 확인 내용(값의 실제 출처, 진입점 앞의 장치, 방어 장치가 하는 일)을 적습니다.
                판정을 스크립트로 한꺼번에 쓰거나 같은 문장을 여러 발견에 붙이지 않습니다(파일:줄이 없거나 발견을 되풀이한 근거는 submit_verdict 가 받지 않음).
                저장소에 없는 라이브러리 코드에 판정이 달려 있으면 그렇다고 적고, 저장소 안에서 동작이 드러나지 않으면 uncertain 으로 둡니다.

                ## 4. 보고
                export_report(format=markdown) 로 보고서를 저장하고, 확정된 취약점을 심각도 순으로 요약해 주세요.
                각 항목에 위치(파일:줄), 공격 예시, 고치는 방법을 짧게 붙입니다. 기각한 발견은 왜 오탐인지 한 줄씩 덧붙입니다.
                """.formatted(target, load, maxPaths);
    }

    static String verifyFindings(String repo) {
        return """
                저장소 %s 의 검증 대기 발견을 다시 검증해 주세요. 모든 설명은 한국어로 씁니다.
                list_findings(repo="%s", status="OPEN", detail=true) 로 목록을 보고, 발견마다 보고서를 그대로 믿지 말고
                read_file·grep_code·get_callers 로 코드를 직접 다시 읽어 입력 출처, 도달 가능성, 방어 장치, 영향을 확인합니다.
                발견을 조사하지 않았다면 verifier="independent", 직접 조사한 발견이면 verifier="self" 로 남깁니다.
                reasoning 에는 다시 읽은 위치(파일:줄)와 발견에 없던 확인 내용을 적고, 같은 문장을 여러 발견에 붙이지 않습니다.
                판단이 서면 submit_verdict 로 confirmed / rejected / uncertain 을 기록하고, 끝나면 판정 결과를 표로 요약해 주세요.
                """.formatted(repo, repo);
    }
}
