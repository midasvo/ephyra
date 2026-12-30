#!/usr/bin/env python3
"""List the review-bot comments on a pull request that have no answer yet.

Usage:
    python3 .claude/skills/pr-review/scripts/unanswered.py <pr> [--repo OWNER/NAME] [--head SHA] [--allow-unreviewed SHA]

For the PR's latest commit it says, per review bot, whether the bot reviewed that commit.
CodeRabbit has a check: it reviewed the commit, is still reviewing it, skipped it (rate limited,
for example) or has no check on it at all (inactive). Qodo has no check: it keeps one PR comment,
"Code Review by Qodo", that names the commit it reviewed. One bot's review of the latest commit
is enough. Then the script lists:

- every inline thread a bot started that nobody but a bot has answered (these block a merge);
- threads where a bot wrote again after the last answer (read them; they do not block);
- findings a bot put only in its review body (CodeRabbit's nitpicks, outside-diff and
  architecture findings), which have no thread to answer in (they do not block);
- the open findings in Qodo's review comment. Each blocks a merge until a PR comment that names
  Qodo quotes the finding's title, so a finding from a later push needs its own answer. Only a
  comment by the owner, a member or a collaborator counts.

--head SHA fails the run when the latest commit is not SHA (the commit whose checks you saw).
--allow-unreviewed SHA accepts a latest commit that no bot reviewed, when it is SHA: the commit
that was read by hand or had an independent review (see the pr-review skill).

Exit codes:
    0  nothing left: every bot thread has an answer and a bot reviewed the latest commit
    1  a bot thread has no answer, a Qodo finding has no answer in a PR comment, a bot is still
       reviewing the latest commit, or the latest commit is not the one given with --head
    2  the script could not run (bad arguments, gh failed)
    3  nothing unanswered, but no bot reviewed the latest commit (and it is not the commit given
       with --allow-unreviewed)

Only the Python standard library and the GitHub CLI (`gh`, logged in) are needed.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys

DEFAULT_REPO = "midasvo/ephyra"

# Review bots that have a check run and comment in inline threads, by GitHub login (without
# "[bot]"), which is also the app slug of the bot's check run, and the name to print.
BOTS = {
    "coderabbitai": "CodeRabbit",
}

# Review bots that have no check and no threads: the whole review is one PR comment, which the
# bot edits after each push.
COMMENT_BOTS = {
    "qodo-code-review": "Qodo",
}

LABELS = {**BOTS, **COMMENT_BOTS}

# Qodo's review comment: its heading, the commit it reviewed (the last such marker in the body),
# and one marker and one numbered summary per open finding.
ANSWER_ROLES = ("OWNER", "MEMBER", "COLLABORATOR")
QODO_REVIEW_HEADING = "Code Review by Qodo"
QODO_COMMIT = re.compile(r"<!--\s*https://github\.com/[^/\s]+/[^/\s]+/commit/([0-9a-f]{40})\s*-->")
QODO_FINDING = re.compile(
    r"<summary>\s*\d+\.\s+(.*?)(?:<code>.*?</code>\s*)?</summary>\s*(?:<br/>\s*)?<!--\s*qodo-finding-id", re.S
)

# Sections of a review body that hold findings without an inline thread.
BODY_SECTIONS = re.compile(
    r"(Nitpick comments|Outside diff range comments|Architecture findings|Duplicate comments)"
    r"\s*\((\d+)\)",
)

QUERY = """
query($owner: String!, $name: String!, $number: Int!, $threads: String, $reviews: String) {
  repository(owner: $owner, name: $name) {
    pullRequest(number: $number) {
      title
      headRefOid
      reviewThreads(first: 100, after: $threads) {
        pageInfo { hasNextPage endCursor }
        nodes {
          id
          isResolved
          isOutdated
          path
          line
          originalLine
          comments(first: 100) {
            pageInfo { hasNextPage endCursor }
            nodes { databaseId author { login } body createdAt url }
          }
        }
      }
      reviews(first: 100, after: $reviews) {
        pageInfo { hasNextPage endCursor }
        nodes { databaseId author { login } state body submittedAt commit { oid } }
      }
    }
  }
}
"""

# The rest of a thread's comments, when it has more than one page.
THREAD_COMMENTS_QUERY = """
query($id: ID!, $after: String) {
  node(id: $id) {
    ... on PullRequestReviewThread {
      comments(first: 100, after: $after) {
        pageInfo { hasNextPage endCursor }
        nodes { databaseId author { login } body createdAt url }
      }
    }
  }
}
"""


class GhError(Exception):
    pass


def gh(*args: str) -> str:
    try:
        result = subprocess.run(
            ["gh", *args],
            capture_output=True,
            text=True,
            encoding="utf-8",
            check=False,
        )
    except FileNotFoundError as e:
        raise GhError("gh is not installed or not on PATH") from e
    if result.returncode != 0:
        raise GhError(f"gh {' '.join(args[:2])} failed: {result.stderr.strip()}")
    return result.stdout


def bot_name(login: str | None) -> str | None:
    """The key in LABELS for a login (GraphQL drops the "[bot]" suffix, REST keeps it)."""
    if not login:
        return None
    login = login.removesuffix("[bot]")
    return login if login in LABELS else None


def fetch_pr_comments(repo: str, number: int) -> list[dict]:
    """The PR's own comments (not the inline ones), oldest first."""
    out = gh("api", "--paginate", f"repos/{repo}/issues/{number}/comments?per_page=100",
             "--jq", ".[] | {login: .user.login, role: .author_association, body: .body, url: .html_url} | @json")
    return [json.loads(line) for line in out.splitlines() if line.strip()]


def qodo_review(comments: list[dict]) -> dict | None:
    """Qodo's review comment: the commit it reviewed and its open findings, each with its answer."""
    review = None
    for comment in comments:
        if bot_name(comment["login"]) == "qodo-code-review" and QODO_REVIEW_HEADING in (comment["body"] or ""):
            review = comment
    if review is None:
        return None
    body = review["body"]
    commits = QODO_COMMIT.findall(body)
    titles = [squash(re.sub(r"<[^>]+>", "", title)) for title in QODO_FINDING.findall(body)]
    # Answers: PR comments that name Qodo, by someone who can write to the repository (anyone can
    # comment on a public pull request). One answers a finding when it quotes its title, so an
    # answer from before a push does not cover a finding that push brought.
    answers = [
        (squash(c["body"] or "").lower(), c["url"])
        for c in comments
        if c.get("role") in ANSWER_ROLES and bot_name(c["login"]) is None and "qodo" in (c["body"] or "").lower()
    ]
    findings = []
    for title in titles:
        answer = next((url for text, url in reversed(answers) if title and title.lower() in text), None)
        findings.append({"title": title or "(no title)", "answer": answer})
    # A finding whose summary has another shape still counts, and cannot be matched to an answer.
    findings += [{"title": "(title not recognised: read the comment)", "answer": None}] * (
        body.count("qodo-finding-id") - len(findings)
    )
    return {"url": review["url"], "commit": commits[-1] if commits else None, "findings": findings}


def fetch_pr(repo: str, number: int) -> dict:
    owner, name = repo.split("/", 1)
    threads: list[dict] = []
    reviews: list[dict] = []
    threads_cursor = reviews_cursor = None
    threads_done = reviews_done = False
    pr = None
    head = None
    while not (threads_done and reviews_done):
        args = ["api", "graphql", "-f", f"query={QUERY}", "-f", f"owner={owner}",
                "-f", f"name={name}", "-F", f"number={number}"]
        if threads_cursor:
            args += ["-f", f"threads={threads_cursor}"]
        if reviews_cursor:
            args += ["-f", f"reviews={reviews_cursor}"]
        data = json.loads(gh(*args))
        if data.get("errors"):
            raise GhError(f"GraphQL: {data['errors'][0].get('message')}")
        pr = data["data"]["repository"]["pullRequest"]
        if pr is None:
            raise GhError(f"no pull request #{number} in {repo}")
        if head is not None and pr["headRefOid"] != head:
            raise GhError("the pull request got a new commit while it was being read: run again")
        head = pr["headRefOid"]
        if not threads_done:
            threads += pr["reviewThreads"]["nodes"]
            page = pr["reviewThreads"]["pageInfo"]
            threads_done = not page["hasNextPage"]
            threads_cursor = page["endCursor"]
        if not reviews_done:
            reviews += pr["reviews"]["nodes"]
            page = pr["reviews"]["pageInfo"]
            reviews_done = not page["hasNextPage"]
            reviews_cursor = page["endCursor"]
    for thread in threads:
        page = thread["comments"]["pageInfo"]
        while page["hasNextPage"]:
            data = json.loads(gh("api", "graphql", "-f", f"query={THREAD_COMMENTS_QUERY}",
                                 "-f", f"id={thread['id']}", "-f", f"after={page['endCursor']}"))
            if data.get("errors"):
                raise GhError(f"GraphQL: {data['errors'][0].get('message')}")
            more = data["data"]["node"]["comments"]
            thread["comments"]["nodes"] += more["nodes"]
            page = more["pageInfo"]
    return {"title": pr["title"], "head": head, "threads": threads, "reviews": reviews}


def bot_checks(repo: str, sha: str) -> dict[str, dict]:
    """The latest check run per bot on a commit, by bot key."""
    data = json.loads(gh("api", f"repos/{repo}/commits/{sha}/check-runs?per_page=100"))
    found: dict[str, dict] = {}
    for run in data.get("check_runs", []):
        key = bot_name((run.get("app") or {}).get("slug"))
        if key is None:
            continue
        if key not in found or (run.get("started_at") or "") > (found[key].get("started_at") or ""):
            found[key] = run
    return found


def squash(text: str) -> str:
    """Text with every run of whitespace as one space, and the Markdown marks around words gone."""
    return re.sub(r"\s+", " ", re.sub(r"[*_`]", "", text)).strip()


def first_line(text: str | None) -> str:
    for line in (text or "").splitlines():
        line = line.strip()
        if line:
            return line
    return ""


def bot_state(key: str, check: dict | None, reviewed_head: bool) -> tuple[str, str]:
    """(state, detail). state is one of: reviewed, reviewing, skipped, no-review, inactive."""
    if check is None:
        if reviewed_head:
            return "reviewed", "reviewed the latest commit"
        return "inactive", "no check and no review on the latest commit"
    status = check.get("status")
    conclusion = check.get("conclusion")
    output = check.get("output") or {}
    detail = first_line(output.get("summary")) or first_line(output.get("title"))
    if status != "completed":
        return "reviewing", f"check '{check['name']}' is {status}: wait for it"
    if reviewed_head:
        return "reviewed", "reviewed the latest commit"
    if conclusion == "success" and "review completed" in detail.lower():
        # CodeRabbit finishes a review that has nothing new without posting one.
        return "reviewed", f"reviewed the latest commit, nothing new to post ({detail})"
    if conclusion in ("skipped", "neutral", "cancelled"):
        return "skipped", f"skipped the latest commit ({conclusion}): {detail}"
    return "no-review", f"check finished ({conclusion}) without a review of the latest commit: {detail}"


def is_review(review: dict) -> bool:
    """A real review, not the empty COMMENTED review GitHub records when a bot answers in a thread."""
    return review.get("state") in ("APPROVED", "CHANGES_REQUESTED") or bool((review.get("body") or "").strip())


def short(sha: str) -> str:
    return sha[:9]


def location(thread: dict) -> str:
    line = thread.get("line") or thread.get("originalLine")
    return f"{thread['path']}:{line}" if line else thread["path"]


def title_of(body: str) -> str:
    """The finding's title: its first wholly bold line, else its first line of real text."""
    lines = [re.sub(r"<[^>]+>", "", line).strip() for line in body.splitlines()]
    for line in lines:
        if re.fullmatch(r"\*\*[^*]+\*\*", line):
            return line.strip("*").strip()[:110]
    for line in lines:
        if not line or (line.startswith("_") and line.endswith("_")):
            continue
        line = line.strip("*# ").strip()
        if line:
            return line[:110]
    return "(no text)"


def architecture_findings(body: str) -> int:
    lines = iter(body.splitlines())
    if next(lines, None) != "<!-- coderabbit-ai-generated:v1 -->":
        return 0
    if next((line for line in lines if line.strip()), None) != "<!-- actionable-findings-layout:v1 -->":
        return 0
    if next((line for line in lines if line.strip()), None) != "## Actionable comments":
        return 0

    count = 0
    fence = ""
    for line in lines:
        delimiter = re.match(r"^ {0,3}(`{3,}|~{3,})(.*)$", line)
        if fence:
            if delimiter and delimiter[1].startswith(fence) and not delimiter[2].strip():
                fence = ""
            continue
        if delimiter:
            fence = delimiter[1]
            continue
        if line == "---":
            break
        if line.startswith("<li><!-- actionable-architecture-row:start --><div>") and line.endswith(
            "</div><!-- actionable-architecture-row:end --></li>"
        ):
            count += 1
    return count


def body_sections(body: str) -> dict[str, int]:
    sections = {name: int(count) for name, count in BODY_SECTIONS.findall(body)}
    architecture_rows = architecture_findings(body)
    if architecture_rows:
        sections["Architecture findings"] = architecture_rows
    return sections


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("pr", type=int, help="pull request number")
    parser.add_argument("--repo", default=DEFAULT_REPO, help=f"OWNER/NAME (default {DEFAULT_REPO})")
    parser.add_argument(
        "--head",
        metavar="SHA",
        help="fail unless the latest commit is SHA (the commit whose checks you saw)",
    )
    parser.add_argument(
        "--allow-unreviewed",
        metavar="SHA",
        help="accept a latest commit no bot reviewed when it is SHA, the commit read by hand or reviewed independently",
    )
    args = parser.parse_args()

    try:
        pr = fetch_pr(args.repo, args.pr)
        checks = bot_checks(args.repo, pr["head"])
        qodo = qodo_review(fetch_pr_comments(args.repo, args.pr))
    except GhError as e:
        print(f"error: {e}", file=sys.stderr)
        return 2

    head = pr["head"]
    print(f"PR #{args.pr}: {pr['title']}")
    print(f"Latest commit: {head}")
    print()

    # Bots on the latest commit.
    print("Bots on the latest commit:")
    states: dict[str, str] = {}
    for key, label in BOTS.items():
        reviewed_head = any(
            bot_name((r.get("author") or {}).get("login")) == key
            and (r.get("commit") or {}).get("oid") == head
            and is_review(r)
            for r in pr["reviews"]
        )
        state, detail = bot_state(key, checks.get(key), reviewed_head)
        states[key] = state
        print(f"  {label}: {state}: {detail}")
    if qodo is None:
        states["qodo-code-review"] = "inactive"
        print("  Qodo: inactive: no review comment on this pull request")
    elif qodo["commit"] == head:
        states["qodo-code-review"] = "reviewed"
        print("  Qodo: reviewed: reviewed the latest commit")
    else:
        states["qodo-code-review"] = "no-review"
        seen = short(qodo["commit"]) if qodo["commit"] else "an unknown commit"
        print(f"  Qodo: no-review: its review is of {seen}, not the latest commit (it can take a few minutes)")
    print()

    # Inline threads a bot started.
    unanswered: list[tuple[dict, dict]] = []
    bot_after_answer: list[tuple[dict, dict]] = []
    for thread in pr["threads"]:
        comments = thread["comments"]["nodes"]
        if not comments:
            continue
        root = comments[0]
        if bot_name((root.get("author") or {}).get("login")) is None:
            continue
        answers = [c for c in comments[1:] if bot_name((c.get("author") or {}).get("login")) is None]
        if not answers:
            unanswered.append((thread, root))
        elif bot_name((comments[-1].get("author") or {}).get("login")) is not None:
            bot_after_answer.append((thread, comments[-1]))

    print(f"Bot comments without an answer: {len(unanswered)}")
    for thread, root in unanswered:
        bot = LABELS[bot_name(root["author"]["login"])]
        flags = [f for f, on in (("resolved", thread["isResolved"]), ("outdated", thread["isOutdated"])) if on]
        suffix = f" [{', '.join(flags)}]" if flags else ""
        print(f"  - {bot} id {root['databaseId']} at {location(thread)}{suffix}")
        print(f"    {title_of(root['body'])}")
        print(f"    {root['url']}")
    print()

    if bot_after_answer:
        print(f"A bot wrote again after the last answer (read these; they do not block): {len(bot_after_answer)}")
        for thread, last in bot_after_answer:
            bot = LABELS[bot_name(last["author"]["login"])]
            print(f"  - {bot} at {location(thread)}: {last['url']}")
        print()

    # Findings only in a review body, from each bot's latest review that has any.
    body_notes: list[str] = []
    for key, label in BOTS.items():
        for review in reversed(pr["reviews"]):
            if bot_name((review.get("author") or {}).get("login")) != key:
                continue
            sections = body_sections(review.get("body") or "")
            if sections:
                parts = ", ".join(f"{name} ({count})" for name, count in sections.items())
                commit = short((review.get("commit") or {}).get("oid") or "")
                body_notes.append(f"  - {label} review {review['databaseId']} on {commit}: {parts}")
                break
    if body_notes:
        print("Findings in a review body, with no thread (answer in a PR comment when they need one):")
        print("\n".join(body_notes))
        print()

    # Qodo's findings are in its one comment, with no thread: a PR comment answers them together.
    qodo_unanswered = 0
    if qodo is not None and qodo["findings"]:
        qodo_unanswered = sum(1 for f in qodo["findings"] if not f["answer"])
        seen = short(qodo["commit"]) if qodo["commit"] else "an unknown commit"
        print(f"Open findings in Qodo's review of {seen}: {len(qodo['findings'])} ({qodo['url']})")
        for finding in qodo["findings"]:
            print(f"  - {finding['title']}")
            print(f"    {'answered in ' + finding['answer'] if finding['answer'] else 'NO ANSWER'}")
        if qodo_unanswered:
            print("  An answer is a PR comment that names Qodo and quotes the finding's title as printed here.")
        print()

    if args.head is not None and (len(args.head) < 7 or not head.startswith(args.head.lower())):
        print(f"NOT READY: the latest commit is {short(head)}, not {args.head}: start the review again.")
        return 1

    reviewing = [LABELS[k] for k, s in states.items() if s == "reviewing"]
    reviewed = [LABELS[k] for k, s in states.items() if s == "reviewed"]
    if unanswered or qodo_unanswered or reviewing:
        reasons = []
        if unanswered:
            reasons.append(f"{len(unanswered)} bot comment(s) without an answer")
        if qodo_unanswered:
            reasons.append(f"{qodo_unanswered} Qodo finding(s) without an answer in a PR comment")
        if reviewing:
            reasons.append(f"still reviewing: {', '.join(reviewing)}")
        print(f"NOT READY: {'; '.join(reasons)}.")
        return 1
    if not reviewed:
        if args.allow_unreviewed and len(args.allow_unreviewed) >= 7 and head.startswith(args.allow_unreviewed.lower()):
            print(f"READY: no bot reviewed {short(head)}; it was reviewed another way (--allow-unreviewed).")
            return 0
        if args.allow_unreviewed:
            print(
                f"NO BOT REVIEW: --allow-unreviewed names {args.allow_unreviewed}, but the latest commit is "
                f"{short(head)}: review that commit too."
            )
            return 3
        print(
            "NO BOT REVIEW: no bot reviewed the latest commit. Read it by hand (a few lines) or get an "
            "independent review of it, then run again with --allow-unreviewed <its sha>."
        )
        return 3
    print(f"READY: every bot comment has an answer; reviewed by {', '.join(reviewed)}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
