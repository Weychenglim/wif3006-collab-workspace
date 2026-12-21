"""Repeatable black-box acceptance tests for the Apache Felix poll hub."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import argparse
import json
import os
import subprocess
import time
from urllib.error import HTTPError
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[1]
VERSION = "0.1.0-SNAPSHOT"
JAR = f"collab-hub-osgi-{VERSION}.jar"
JAVA = str(Path(os.environ["JAVA_HOME"]) / "bin" / "java") if "JAVA_HOME" in os.environ else "java"
POLL = {"question": "Which demo slot suits the team?", "options": ["Tuesday", "Thursday"]}


def request(port, actor, method="GET", path="", body=None, workspace="studio"):
    headers = {"Content-Type": "application/json"}
    if actor is not None:
        headers["X-Hub-Demo-Actor"] = actor
    payload = None if body is None else json.dumps(body).encode()
    req = Request(f"http://127.0.0.1:{port}/api/workspaces/{workspace}/hub{path}",
                  data=payload, headers=headers, method=method)
    try:
        with urlopen(req, timeout=6) as response:
            result = response.read()
            return response.status, json.loads(result) if result else None
    except HTTPError as error:
        with error:
            return error.code, json.loads(error.read())


def expect(port, status, actor, method="GET", path="", body=None, workspace="studio"):
    actual, payload = request(port, actor, method, path, body, workspace)
    assert actual == status, (port, actor, method, path, status, actual, payload)
    return payload


class Runtime:
    def __init__(self, model, directory, port):
        self.model = model
        self.port = port
        self.directory = directory
        self.directory.mkdir(parents=True)
        self.logs = self.directory / "runtime.log"
        self.process = None
        self.output = None

    def start(self):
        database = "jdbc:h2:file:" + (self.directory / "hub").as_posix()
        target = ROOT / "osgi/hub-runtime/target"
        cp = os.pathsep.join([str(target / JAR), str(target / "lib" / "*")])
        cache = self.directory / "felix"
        args = [JAVA, f"-Dhub.port={self.port}", f"-Dhub.db={database}", f"-Dhub.osgi.cache={cache}",
                "-cp", cp, "team15.osgi.launch.Main", str(target)]
        self.output = self.logs.open("ab")
        self.process = subprocess.Popen(args, cwd=ROOT, stdin=subprocess.PIPE, stdout=self.output,
                                        stderr=subprocess.STDOUT, text=True)
        try:
            deadline = time.monotonic() + 35
            while time.monotonic() < deadline:
                if self.process.poll() is not None:
                    break
                try:
                    if request(self.port, "alice")[0] == 200:
                        return
                except (OSError, TimeoutError):
                    pass
                time.sleep(0.2)
            raise RuntimeError(f"{self.model} did not start\n{self.logs.read_text(errors='replace')}")
        except BaseException:
            self.stop()
            raise

    def command(self, text):
        self.process.stdin.write(text + "\n")
        self.process.stdin.flush()

    def stop(self):
        if self.process and self.process.poll() is None:
            if self.model == "Apache Felix OSGi":
                self.command("quit")
                try:
                    self.process.wait(timeout=8)
                except subprocess.TimeoutExpired:
                    self.process.terminate()
            else:
                self.process.terminate()
            self.process.wait(timeout=15)
        if self.process and self.process.stdin:
            self.process.stdin.close()
        if self.output:
            self.output.close()


def verify(runtime):
    port = runtime.port
    results = []

    def passed(test, label, actual):
        results.append({"id": test, "scenario": label, "observed": actual, "status": "PASS"})

    initial = expect(port, 200, "alice")
    assert initial["activity"][0]["action"] == "Workspace created" and not initial["polls"]
    passed("T01", "Load workspace timeline", "Existing workspace event and empty poll list returned")
    expect(port, 401, None)
    expect(port, 403, "alice", workspace="other-studio")
    passed("T02", "Require identity and membership", "Missing identity returned 401 and non-member returned 403")

    expect(port, 204, "maya", "PUT", "/mute", {"muted": True})
    expect(port, 400, "alice", "POST", "/polls", {"question": "Repeated?", "options": ["Yes", " yes "]})
    assert not expect(port, 200, "alice")["polls"]
    passed("T03", "Validate poll creation", "Duplicate choices returned 400 and no poll was saved")

    first = expect(port, 201, "alice", "POST", "/polls", POLL)["id"]
    maya = expect(port, 200, "maya")
    ben = expect(port, 200, "ben")
    alice = expect(port, 200, "alice")
    assert len(alice["polls"]) == 1 and alice["activity"][0]["action"] == "Poll published"
    assert ben["unread"] == 1 and ben["alerts"][0]["pollId"] == first
    assert ben["alerts"][0]["channel"] == "In-app" and alice["unread"] == 0
    assert maya["muted"] is True and maya["unread"] == 0 and maya["polls"][0]["id"] == first
    passed("T04", "Publish and dispatch", "Poll and audit event committed with one in-app alert for Ben")
    passed("T05", "Respect mute preference", "Maya saw the poll while her unread count stayed zero")

    expect(port, 400, "ben", "PUT", f"/polls/{first}/vote", {"option": 8})
    expect(port, 204, "ben", "PUT", f"/polls/{first}/vote", {"option": 1})
    expect(port, 204, "ben", "PUT", f"/polls/{first}/vote", {"option": 1})
    expect(port, 409, "ben", "PUT", f"/polls/{first}/vote", {"option": 0})
    view = expect(port, 200, "ben")["polls"][0]
    assert view["votes"] == 1 and view["myVote"] == 1 and view["options"][1]["votes"] == 1
    assert "ballots" not in view
    passed("T06", "Vote with validation and retry", "Invalid option 400, retry unchanged, changed ballot 409 and total 1")

    alert_id = ben["alerts"][0]["id"]
    expect(port, 404, "maya", "PUT", f"/alerts/{alert_id}/read")
    expect(port, 204, "ben", "PUT", f"/alerts/{alert_id}/read")
    ben = expect(port, 200, "ben")
    assert ben["unread"] == 0 and ben["alerts"][0]["read"]
    passed("T07", "Read one alert", "Another member got 404 and Ben's unread badge changed from 1 to 0")

    expect(port, 403, "ben", "PUT", f"/polls/{first}/close")
    expect(port, 204, "alice", "PUT", f"/polls/{first}/close")
    expect(port, 409, "maya", "PUT", f"/polls/{first}/vote", {"option": 0})
    closed = expect(port, 200, "alice")
    assert closed["polls"][0]["closed"] and closed["activity"][0]["action"] == "Poll closed"
    passed("T08", "Close and retain totals", "Ben denied, Alice closed the poll, late vote rejected and closure logged")

    expect(port, 204, "maya", "PUT", "/mute", {"muted": False})
    second = expect(port, 201, "alice", "POST", "/polls", {**POLL, "question": "Pick a review day"})["id"]
    assert expect(port, 200, "maya")["unread"] == 1
    expect(port, 204, "maya", "PUT", "/alerts/read")
    assert expect(port, 200, "maya")["unread"] == 0
    passed("T09", "Unmute and mark all read", "New deliveries resumed and mark-all cleared the unread count")

    with ThreadPoolExecutor(2) as pool:
        authors = ["ben", "maya"]
        jobs = [pool.submit(request, port, actor, "PUT", f"/polls/{second}/vote", {"option": index})
                for index, actor in enumerate(authors)]
        assert [job.result()[0] for job in jobs] == [204, 204]
    assert expect(port, 200, "alice")["polls"][0]["votes"] == 2
    passed("T10", "Concurrent votes", "Two concurrent successful votes produced a total of two")

    assert expect(port, 200, "maya", workspace="other-studio")["polls"] == []
    passed("T11", "Workspace isolation", "Maya's second workspace returned an empty poll list")

    if runtime.model == "Apache Felix OSGi":
        runtime.command("priority on")
        end = time.monotonic() + 8
        while time.monotonic() < end and expect(port, 200, "alice")["dispatcher"] != "Priority in-app":
            time.sleep(.15)
        assert expect(port, 200, "alice")["dispatcher"] == "Priority in-app"
        priority = expect(port, 201, "alice", "POST", "/polls", {**POLL, "question": "Priority check"})["id"]
        alert = expect(port, 200, "ben")["alerts"][0]
        assert alert["pollId"] == priority and alert["channel"] == "Priority in-app"
        runtime.command("priority off")
        end = time.monotonic() + 8
        while time.monotonic() < end and expect(port, 200, "alice")["dispatcher"] != "In-app":
            time.sleep(.15)
        assert expect(port, 200, "alice")["dispatcher"] == "In-app"
        passed("T12", "Rebind dispatcher live", "Rank 100 provider delivered the alert and stopping it restored rank 0")
    else:
        assert expect(port, 200, "alice")["dispatcher"] == "In-app"
        passed("T12", "Verify Spring dispatcher bean", "Configured In-app bean selected through the Spring context")

    runtime.stop()
    runtime.start()
    polls = expect(port, 200, "alice")["polls"]
    assert next(item for item in polls if item["id"] == first)["closed"]
    assert next(item for item in polls if item["id"] == second)["votes"] == 2
    assert expect(port, 200, "maya")["muted"] is False
    assert next(item for item in expect(port, 200, "ben")["alerts"] if item["id"] == alert_id)["read"]
    passed("T13", "Restart with the same database", "Closed poll, votes, preference and read alert persisted")
    return results


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--evidence-dir", type=Path, required=True)
    options = parser.parse_args()
    start = time.strftime("%Y%m%d-%H%M%S")
    runs = {}
    for model, folder, port in [("Apache Felix OSGi", "osgi", 18776)]:
        runtime = Runtime(model, options.evidence_dir.resolve() / start / folder, port)
        try:
            runtime.start()
            runs[model] = verify(runtime)
            print(f"{model}: {len(runs[model])} scenarios passed", flush=True)
        finally:
            runtime.stop()
    evidence = options.evidence_dir / start / "results.json"
    evidence.write_text(json.dumps(runs, indent=2) + "\n", encoding="utf-8")
    print(evidence)


if __name__ == "__main__":
    main()
