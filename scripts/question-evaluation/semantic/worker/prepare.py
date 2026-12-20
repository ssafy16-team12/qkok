"""격리된 시험용 소스 조립. 원본 프로젝트와 Flyway 이력은 건드리지 않는다."""
from pathlib import Path
import shutil
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
STREAM = "a3ca9997435b767b4a95e437a726df2f79811bf0"
RULES = "3b8eb642430ba33447c60c1fed45f60ff2e6aa6a"
PACKAGE = "backend/src/main/java/com/team12/platform/question/classifier"


def replace(file, old, new):
    text = file.read_text()
    if text.count(old) != 1:
        raise ValueError(f"Unexpected source in {file}")
    file.write_text(text.replace(old, new))


def prepare(dest):
    dest.mkdir()
    archive = subprocess.check_output(["git", "archive", STREAM, "backend"], cwd=ROOT)
    subprocess.run(["tar", "-x", "-C", dest], input=archive, check=True)
    folder = dest / PACKAGE
    for name in ["QuestionExpression.java", "QuestionGroupMatcher.java", "QuestionGroupPlacementRepository.java"]:
        (folder / name).write_bytes(subprocess.check_output(["git", "show", f"{RULES}:{PACKAGE}/{name}"], cwd=ROOT))
    for file in (HERE.parent / "Rejection.java", HERE / "LivePlacement.java", HERE / "ReviewClient.java"):
        shutil.copy(file, folder)
    models = folder / "GmsQuestionModels.java"
    replace(models, "text-embedding-3-small", "text-embedding-3-large")
    replace(models, "oai-te3s-1536-sym-v1", "qa125-te3l-1536")
    replace(models, "private String prepare(", "String prepare(")
    replace(models, "return request.get();", "return ReviewClient.limited(request);")
    replace(models, "call(() -> chatModel.call(prompt))",
            'call(() -> ReviewClient.measure("classify", texts.size(), () -> chatModel.call(prompt)))')
    replace(models, "call(() -> embeddingModel.call(new EmbeddingRequest(inputs, options)))",
            'call(() -> ReviewClient.measure("embed", texts.size(), () -> embeddingModel.call(new EmbeddingRequest(inputs, options))))')

    # 재판정을 기다리는 방의 완료 벡터가 매 순회마다 작업 슬롯을 차지하지 않게 한다.
    repo = folder / "QuestionClassificationRepository.java"
    replace(repo, "OR q.embedding_profile IS DISTINCT FROM :profile OR NOT EXISTS (",
            "OR q.embedding_profile IS DISTINCT FROM :profile OR (q.chat_room_id <> ALL(:placing) AND NOT EXISTS (")
    replace(repo, "))\n\t\t\tORDER BY COALESCE", ")))\n\t\t\tORDER BY COALESCE")
    replace(repo, '.param("afterRoomId", afterRoomId)',
            '.param("placing", new SqlArrayValue("bigint", LivePlacement.activeRooms()))\n\t\t\t.param("afterRoomId", afterRoomId)')

    # QA-122의 검색·생성·편입·질문자 수 SQL을 임시 배정과 실제 반영에서 공유한다.
    placement = folder / "QuestionGroupPlacementRepository.java"
    replace(placement, "private final JdbcClient jdbc;", "private final JdbcClient jdbc;\n\tprivate final LivePlacement live;")
    text = placement.read_text()
    start = text.index("\t// 늦게 끝나는")
    end = text.index("\t\tlong groupId = match")
    placement.write_text(text[:start] + """	void placeReady(long roomId) {
		live.schedule(roomId, this);
	}

	void store(long roomId, long questionId, Match match) {
""" + text[end:])
    replace(placement, "private List<Match> findMatches", "List<Match> findMatches")
    with (dest / "backend/build.gradle").open("a") as build:
        build.write("""
tasks.register("workerClasspath") {
    dependsOn classes
    doLast { file("build/worker.cp").text = sourceSets.main.runtimeClasspath.asPath }
}
""")


if __name__ == "__main__":
    prepare(Path(sys.argv[1]).resolve())
