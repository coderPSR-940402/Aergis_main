"""Render only reachable Git changes. Missing history or measurements are explicit."""
import io
import json
import os
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile, BadZipFile

from build_delivery import output

SECTIONS = {
    'New features': r'feat(?:ure)?|add|introduce|implement',
    'Bug fixes': r'fix|repair|correct|revert|resolve',
    'Performance improvements': r'perf|performance|optimize|reduce|speed',
    'Reliability improvements': r'reliability|harden|protect|guard|stabilize|prevent',
    'UI changes': r'ui|ux|style|redesign|layout',
    'Technical and dependency changes': r'build|ci|deps|chore|test|docs|refactor|upgrade|bump',
}


def history(base, head):
    sections = {section: [] for section in (*SECTIONS, 'Other changes')}
    if head.endswith('-dirty'):
        return 'Local edits are uncommitted. No Git change list is attributed to this APK.', sections
    if not base:
        return 'No previous verified revision available.', sections
    if not all(re.fullmatch('[0-9a-f]{40}', sha) for sha in (base, head)):
        raise ValueError('Expected immutable comparison revisions')
    if base == head:
        return 'Same revision as the comparison build.', sections
    if subprocess.run(['git', 'merge-base', '--is-ancestor', base, head], capture_output=True).returncode:
        return 'History missing or comparison is not an ancestor.', sections
    span = f'{base}..{head}'
    # Attribute commits in merged branches to the enclosing PR, without listing
    # the merge wrapper a second time. Squash commits retain their own PR suffix.
    prs = {}
    for line in output('git', 'log', '--merges', '--format=%H %s', span).splitlines():
        match = re.match(r'([a-f0-9]+) Merge pull request #(\d+) ', line)
        if match:
            merge, number = match.groups()
            for sha in output('git', 'rev-list', f'{merge}^1..{merge}^2').splitlines():
                prs[sha] = int(number)
    for line in output('git', 'log', '--no-merges', '--reverse', '--format=%H %s', span).splitlines():
        sha, _, title = line.partition(' ')
        suffix = re.search(r'\(#(\d+)\)$', title)
        pr = int(suffix[1]) if suffix else prs.get(sha)
        section = next((name for name, pattern in SECTIONS.items()
                        if re.match(rf'^(?:{pattern})\b', title, re.I)), 'Other changes')
        sections[section].append(dict(commit=sha, title=title, pr=pr))
    return ('Commit descriptions only. Device outcomes are unverified.' if any(sections.values())
            else 'No non-merge commits in this comparison.'), sections


def prior_sizes(archive, sha):
    with ZipFile(archive) as z:
        record = json.loads(z.read('baseline.json'))
        if record['commit'] != sha:
            return {}
        if 'apks' in record:
            return {k: int(v['bytes']) for k, v in record['apks'].items()}
        return {kind: z.getinfo(f'app/build/outputs/apk/{kind}/{file}').file_size
                for kind, file in [('debug', 'app-debug.apk'), ('release', 'app-release-unsigned.apk')]}


def measurements(meta):
    base = meta.get('comparison')
    if meta['origin'] == 'Local':
        archive = os.getenv('AERGIS_PREVIOUS_ARCHIVE')
        return prior_sizes(archive, base) if archive and base else {}
    if not base or base == meta['commit'] or not os.getenv('GH_TOKEN') or meta['origin'] == 'Production':
        return {}
    # Only read verified main artifacts. Never execute downloaded content.
    api = f"repos/{meta['repository']}/actions"
    try:
        runs = json.loads(output('gh', 'api', f'{api}/workflows/ci.yml/runs?branch=main&status=success&head_sha={base}'))
        for run in runs['workflow_runs']:
            if run['head_sha'] != base or run['event'] == 'pull_request':
                continue
            artifacts = json.loads(output('gh', 'api', f"{api}/runs/{run['id']}/artifacts"))
            for item in artifacts['artifacts']:
                if not item['expired'] and item['name'] in ('Aergis-Verification', f'Aergis-apks-{base}'):
                    # Redirect failures can include a temporary signed URL in stderr.
                    data = subprocess.check_output(['gh', 'api', f"{api}/artifacts/{item['id']}/zip"],
                                                   stderr=subprocess.PIPE, timeout=90)
                    return prior_sizes(io.BytesIO(data), base)
    except (OSError, KeyError, TypeError, ValueError, BadZipFile, subprocess.SubprocessError) as exc:
        print('Prior measurements unavailable:', type(exc).__name__)
    return {}


def generate(meta, previous, directory):
    note, sections = history(meta.get('comparison'), meta['commit'])
    context = 'PR validation' if meta['origin'] == 'PR' else meta['origin']
    repo = 'https://github.com/' + meta['repository']
    head = meta['commit']
    source = f'`{head}`' if context == 'Local' else f'[{head}]({repo}/commit/{head})'
    lines = ['# Aergis changelog', '', f"**{context} · {meta['version_name']}**",
             f"Product {meta['product_version']} · {meta['channel']} · build {meta['run_number'] or 'local'} · "
             f"attempt {meta['run_attempt'] or 'unavailable'} · {meta['build_date']}", '',
             f'Source {source}',
             f"Previous revision `{meta.get('comparison') or 'unavailable'}`", '', note]
    if meta.get('pull_request'):
        lines.append(f"[PR #{meta['pull_request']}]({repo}/pull/{meta['pull_request']})")
    for name, entries in sections.items():
        lines.extend(['', '## '+name])
        if not entries:
            lines.append('No entries.')
        for entry in entries:
            sha, pr = entry['commit'], entry['pr']
            title = re.sub(r'([\\`*\[\]<>_])', r'\\\1', entry['title'])
            if context == 'Local':
                lines.append(f'- {title} (`{sha[:7]}`)')
            else:
                link = f' · [PR #{pr}]({repo}/pull/{pr})' if pr else ''
                lines.append(f'- {title} ([{sha[:7]}]({repo}/commit/{sha})){link}')
    lines += ['', '## APK sizes', '']
    sizes = {}
    for kind, apk in meta['apks'].items():
        size = apk['bytes']
        delta = size - previous[kind] if kind in previous else None
        sizes[kind] = dict(bytes=size, difference=delta)
        change = f'{delta:+,} bytes' if delta is not None else 'no comparable measurement'
        lines.append(f'- {kind} · {size:,} bytes ({change})')
    directory.mkdir(parents=True, exist_ok=True)
    (directory/'changelog.json').write_text(json.dumps(dict(meta, context=context, note=note,
                                                        sections=sections, sizes=sizes), indent=2)+'\n')
    markdown = '\n'.join(lines)+'\n'
    (directory/'changelog.md').write_text(markdown)
    if os.getenv('GITHUB_STEP_SUMMARY'):
        with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as summary:
            summary.write(markdown if len(markdown.encode()) < 900000 else
                          '\n'.join(lines[:8])+'\nSee the complete Aergis-Changelog artifact.\n')


if __name__ == '__main__':
    root = Path('build/delivery')
    data = json.loads((root/'Verification/baseline.json').read_text())
    generate(data, measurements(data), root/'Changelog')
