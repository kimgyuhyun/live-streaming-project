# 개발 환경 설정

새 PC·새 클론에서 설정할 때, 또는 테스트·미리보기 서버가 이상하게 동작할 때 읽는다.

- **커밋 훅을 켠다:** `git config core.hooksPath .githooks`. `perf/`가 바뀐 커밋이면 `.githooks/pre-commit`이 perf lint를 돌린다. 안 켜면 경고 없이 꺼져 있다(하네스 `verify`의 lint만 남는다).
- **테스트 Oracle 재사용을 켠다:** `~/.testcontainers.properties`에 `testcontainers.reuse.enable=true` 한 줄. 켜면 Gradle 실행이 끝나도 테스트용 Oracle 컨테이너(약 2.4GB 메모리)가 남아 다음 실행이 기동 60초 남짓을 건너뛴다. 실행마다 빈 사용자(`T_…`)를 새로 만들어 쓰므로 데이터·마이그레이션이 섞이지 않는다(`TestcontainersConfiguration`). 안 켜면 실행마다 새로 띄운다. 메모리가 필요하면 `docker stop`으로 내리고, 내린 컨테이너는 다시 쓰지 않으니 `docker rm`으로 지운다.
- **JDK 21:** 이 PC는 `JAVA_HOME`·PATH를 일부러 잡아 두지 않았고, JDK는 IntelliJ가 받아 둔 `~/.jdks/liberica-21.0.7`이다. `harness.json`의 Gradle 명령은 `JAVA_HOME`이 없으면 이 경로를 쓴다.
- **`.claude/launch.json`**(앱의 브라우저 미리보기로 `backend`·`frontend` 서버를 띄우는 설정)에는 **이 PC 전용 절대 경로가 두 개** 있다. `backend`의 `runtimeExecutable`(`C:/live-streaming-project/backend/gradlew.bat`)과 `env.JAVA_HOME`(`C:/Users/USER/.jdks/liberica-21.0.7`)이다. 다른 PC에서는 저장소 위치와 JDK 21 경로에 맞게 이 둘을 고친다. JSON이라 파일 안에 주석을 달 수 없어 여기 적는다.
