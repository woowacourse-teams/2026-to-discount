"""배포 워크플로 셸을 파일에서 그대로 떼어 돌린다(#613).

워크플로 셸은 단위 시험이 없어 병합하자마자 운영 배포 경로에서 처음 돌았다. 여기서는 글자를 옮겨 적지 않고
워크플로 파일에서 해당 줄을 읽어 bash로 돌린다. 워크플로를 고치면 이 시험이 고친 셸을 본다.

- mono `.github/workflows/mirror-deploy-repos.yml`의 `.github` 지킴 검사(api 미러가 `--delete`로 덮기 전).
- `api/.github/workflows/deploy.yml`의 `DEPLOY_DIR` 빈 값 검사와 서버 경로를 글자로 적지 않는 것.

mono 체크아웃에서만 돈다. 미러 저장소에는 mono `.github/`가 없지만 거기서는 이 시험을 돌리지 않는다.
"""
import os
import re
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

API = Path(__file__).resolve().parents[2]
MONO = API.parent
MIRROR_YML = MONO / ".github" / "workflows" / "mirror-deploy-repos.yml"
DEPLOY_YML = API / ".github" / "workflows" / "deploy.yml"
API_REPO = "nn98/delivery-discount-api"


def _block(lines, start, end_pred):
    """start 줄부터 end_pred가 참인 줄까지(포함) 떼어 start 줄 들여쓰기만큼 내어 쓴다."""
    indent = len(lines[start]) - len(lines[start].lstrip())
    out = []
    for i in range(start, len(lines)):
        out.append(lines[i][indent:])
        if i > start and end_pred(lines[i], indent):
            return out, i
    raise AssertionError("블록 끝을 찾지 못했다")


def _run_bash(script, *, cwd, env_extra, flags):
    with tempfile.NamedTemporaryFile("w", suffix=".sh", delete=False, encoding="utf-8", newline="\n") as f:
        f.write(script)
        path = f.name
    try:
        env = {**os.environ, **env_extra}
        return subprocess.run(["bash", *flags, path], cwd=cwd, env=env, capture_output=True,
                              encoding="utf-8", errors="replace")
    finally:
        os.unlink(path)


BASH = shutil.which("bash")
FLAG_SETS = (["-e"], ["-eo", "pipefail"])  # Actions 기본 셸은 bash -e, shell: bash를 적으면 -eo pipefail


@unittest.skipUnless(BASH, "bash가 없다")
class MirrorGithubGuardTest(unittest.TestCase):
    """미러에만 있는 .github 파일이 있으면 지우지 않고 실패, 없으면 통과. 개수 줄은 늘 찍는다."""

    @classmethod
    def setUpClass(cls):
        text = MIRROR_YML.read_text(encoding="utf-8")
        lines = text.splitlines()
        starts = [i for i, l in enumerate(lines) if "ONLY_MIRROR=$(comm" in l]
        assert len(starts) == 1, f"지킴 검사 시작 줄이 {len(starts)}개다"
        block, end = _block(lines, starts[0], lambda l, ind: l.strip() == "fi" and len(l) - len(l.lstrip()) == ind)
        rsync = [i for i, l in enumerate(lines) if "rsync -a --delete" in l]
        assert rsync and end < rsync[0], "지킴 검사가 rsync보다 앞에 있어야 한다"
        script = "\n".join(block) + "\n"
        script = (script.replace("/tmp/target", '"$TARGET"')
                  .replace("${{ matrix.dir }}", "api")
                  .replace("${{ matrix.repo }}", API_REPO))
        assert "${{" not in script, script
        cls.script = script

    def _case(self, mirror_files):
        with tempfile.TemporaryDirectory() as d:
            mono = Path(d) / "mono"
            target = Path(d) / "target"
            (mono / "api" / ".github" / "workflows").mkdir(parents=True)
            (mono / "api" / ".github" / "workflows" / "deploy.yml").write_text("name: Build and Deploy\n")
            target.mkdir()
            for rel in mirror_files:
                p = target / rel
                p.parent.mkdir(parents=True, exist_ok=True)
                p.write_text("old\n")
            results = [_run_bash(self.script, cwd=mono, env_extra={"TARGET": target.as_posix()}, flags=f)
                       for f in FLAG_SETS]
            # 지킴 검사는 아무것도 지우지 않는다
            for rel in mirror_files:
                self.assertTrue((target / rel).exists(), rel)
            return results

    def test_same_deploy_yml_on_both_sides_passes(self):
        for r in self._case([".github/workflows/deploy.yml"]):
            self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
            self.assertIn("미러에만 있는 파일 0개, mono 쪽 1개", r.stdout)
            self.assertNotIn("::error::", r.stdout)

    def test_extra_file_only_in_mirror_fails_and_lists_it(self):
        for r in self._case([".github/workflows/deploy.yml", ".github/extra.yml"]):
            self.assertEqual(r.returncode, 1, r.stdout + r.stderr)
            self.assertIn("미러에만 있는 파일 1개, mono 쪽 1개", r.stdout)
            self.assertIn(f"::error::{API_REPO}에만 있는 .github 파일이 있다", r.stdout)
            self.assertIn(".github/extra.yml", r.stdout)

    def test_mirror_without_github_dir_passes(self):
        for r in self._case([]):
            self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
            self.assertIn("미러에만 있는 파일 0개, mono 쪽 1개", r.stdout)


class MirrorExcludeGithubTest(unittest.TestCase):
    """web 미러는 계속 .github를 제외한다. api만 복사한다."""

    @classmethod
    def setUpClass(cls):
        cls.lines = [l.strip() for l in MIRROR_YML.read_text(encoding="utf-8").splitlines()]

    def test_only_api_keeps_github(self):
        keep, current = {}, None
        for l in self.lines:
            if m := re.fullmatch(r"- dir: (\S+)", l):
                current = m[1]
                keep[current] = None
            elif m := re.fullmatch(r"keep_github: (\S+)", l):
                keep[current] = m[1]
        self.assertEqual(keep, {"web": "false", "api": "true"})

    def test_rsync_excludes_github_unless_keep_github(self):
        # 기본값은 제외, keep_github가 true일 때만 비운다
        flow = [l for l in self.lines if l.startswith("EXCLUDE_GITHUB=") or "matrix.keep_github" in l]
        self.assertEqual(flow, ["EXCLUDE_GITHUB=(--exclude '.github/')",
                                'if [ "${{ matrix.keep_github }}" = true ]; then',
                                "EXCLUDE_GITHUB=()"])
        starts = [i for i, l in enumerate(self.lines) if l.startswith("rsync ")]
        self.assertEqual(len(starts), 1)
        end = next(i for i in range(starts[0], len(self.lines)) if not self.lines[i].endswith("\\"))
        self.assertIn('"${EXCLUDE_GITHUB[@]}" \\', self.lines[starts[0]:end + 1])


class DeployDirTest(unittest.TestCase):
    """배포 폴더 경로는 공개 저장소에 글자로 두지 않고 저장소 변수로 받는다. 비면 빌드 전에 멈춘다."""

    @classmethod
    def setUpClass(cls):
        cls.text = DEPLOY_YML.read_text(encoding="utf-8")
        cls.lines = cls.text.splitlines()

    def test_deploy_dir_comes_from_repository_variable(self):
        self.assertIn("DEPLOY_DIR: ${{ vars.DEPLOY_DIR }}", self.text)
        # 절대 경로 글자가 어디에도 없다(주석 포함)
        self.assertIsNone(re.search(r"(^|[\s:=\"'])/home/", self.text, re.M))
        self.assertIsNone(re.search(r"DEPLOY_DIR:\s*/", self.text))

    def _check_step(self):
        starts = [i for i, l in enumerate(self.lines) if l.strip() == "- name: DEPLOY_DIR 확인"]
        self.assertEqual(len(starts), 1)
        run = next(i for i in range(starts[0], len(self.lines)) if self.lines[i].strip() == "run: |")
        body_indent = len(self.lines[run + 1]) - len(self.lines[run + 1].lstrip())
        body = []
        for l in self.lines[run + 1:]:
            if l.strip() and len(l) - len(l.lstrip()) < body_indent:
                break
            body.append(l[body_indent:])
        return starts[0], "\n".join(body) + "\n"

    def test_check_step_runs_before_checkout_and_build(self):
        start, _ = self._check_step()
        checkout = next(i for i, l in enumerate(self.lines) if "actions/checkout" in l)
        build = next(i for i, l in enumerate(self.lines) if "./gradlew build" in l)
        self.assertLess(start, checkout)
        self.assertLess(start, build)

    @unittest.skipUnless(BASH, "bash가 없다")
    def test_empty_deploy_dir_fails_with_reason(self):
        _, script = self._check_step()
        with tempfile.TemporaryDirectory() as d:
            for flags in FLAG_SETS:
                empty = _run_bash(script, cwd=d, env_extra={"DEPLOY_DIR": ""}, flags=flags)
                self.assertEqual(empty.returncode, 1, empty.stdout + empty.stderr)
                self.assertIn("::error::저장소 변수 DEPLOY_DIR가 비어 있다", empty.stdout)
                given = _run_bash(script, cwd=d, env_extra={"DEPLOY_DIR": d}, flags=flags)
                self.assertEqual(given.returncode, 0, given.stdout + given.stderr)
                self.assertNotIn("::error::", given.stdout)


if __name__ == "__main__":
    unittest.main()
