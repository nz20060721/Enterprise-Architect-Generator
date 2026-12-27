"""Analyze pinned source files as data. No checkout, build, import or execution of repository code."""
import argparse
import hashlib
import json
import platform
import re
import subprocess
import tempfile
import urllib.request
import zipfile
from pathlib import Path, PurePosixPath

from benchmark_source import ROOT, measure, psutil

# References are directed inheritance/implementation edges within the named classifiers only.
CASES = {
    'java': {
        'repo': 'google/gson', 'sha': 'e44a74aa314719656369f5f6773fe0d358f8a8cd',
        'scope': 'gson/src/main/java/com/google/gson', 'license': 'Apache-2.0',
        'licenseHash': 'cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30',
        'light': ['JsonArray.java', 'JsonElement.java', 'JsonObject.java'],
        'reference': [('com.google.gson.JsonArray', 'com.google.gson.JsonElement'),
                      ('com.google.gson.JsonObject', 'com.google.gson.JsonElement')]},
    'python': {
        'repo': 'psf/requests', 'sha': '411597aec6a58dd07c89e27edfd3c092fc5a9cb8',
        'scope': 'src/requests', 'license': 'Apache-2.0',
        'licenseHash': '09e8a9bcec8067104652c168685ab0931e7868f9c8284b66f5ae6edae5f1130b',
        'light': ['models.py', 'sessions.py'],
        'reference': [('models.Request', 'models.RequestHooksMixin'),
                      ('models.PreparedRequest', 'models.RequestHooksMixin'),
                      ('models.PreparedRequest', 'models.RequestEncodingMixin'),
                      ('sessions.Session', 'sessions.SessionRedirectMixin')]},
    'typescript': {
        'repo': 'microsoft/tsyringe', 'sha': '78222334f49265ea2874fac2c73284345c1124d9',
        'scope': 'src', 'license': 'MIT',
        'licenseHash': '27ebda9d51f0a56b7e281ccd8230a27236dcb51c05f64b07869ecf6e965d68b0',
        'light': ['registry.ts', 'registry-base.ts', 'interceptors.ts'],
        'reference': [('registry.Registry', 'registry-base.RegistryBase'),
                      ('interceptors.PreResolutionInterceptors', 'registry-base.RegistryBase'),
                      ('interceptors.PostResolutionInterceptors', 'registry-base.RegistryBase')]}
}


def sources(case, language, cache, root, light):
    archive = cache / (language + '.zip')
    if not archive.exists():
        url = f"https://codeload.github.com/{case['repo']}/zip/{case['sha']}"
        with urllib.request.urlopen(url, timeout=60) as response:
            data = response.read(32 * 1024 * 1024 + 1)
        if len(data) > 32 * 1024 * 1024:
            raise ValueError('Archive exceeds limit')
        archive.write_bytes(data)
    prefix = case['repo'].split('/')[1] + '-' + case['sha'] + '/'
    scope = prefix + case['scope'] + '/'
    extension = {'java': '.java', 'python': '.py', 'typescript': '.ts'}[language]
    files = []
    with zipfile.ZipFile(archive) as z:
        if hashlib.sha256(z.read(prefix + 'LICENSE')).hexdigest() != case['licenseHash']:
            raise ValueError('Unexpected license')
        for member in z.infolist():
            if not member.filename.startswith(scope) or not member.filename.endswith(extension):
                continue
            relative = member.filename[len(scope):]
            if light and relative not in case['light']:
                continue
            path = PurePosixPath(relative)
            if path.is_absolute() or '..' in path.parts or '\\' in relative or ':' in relative:
                raise ValueError('Invalid source path')
            if member.file_size > 512 * 1024 or len(files) >= 1000:
                raise ValueError('Source limit exceeded')
            dest = root.joinpath(*path.parts)
            dest.parent.mkdir(parents=True, exist_ok=True)
            with dest.open('xb') as out:
                out.write(z.read(member))
            files.append(dest)
    if not files or (light and len(files) != len(case['light'])):
        raise ValueError('Incomplete source selection')
    return files


def code_lines(files, language):
    # Physical nonblank lines after approximate comment removal, not a statement count.
    pattern = r'(?m)^[ \t]*#[^\n]*' if language == 'python' else r'/\*.*?\*/|//[^\n]*'
    return sum(bool(line.strip()) for file in files
               for line in re.sub(pattern, lambda m: '\n' * m.group().count('\n'),
                                  file.read_text(encoding='utf-8'), flags=re.S).splitlines())


def score(result, reference):
    ids = {s['id']: s['symbol'] for s in result['symbols']}
    names = {name for pair in reference for name in pair}
    expected = set(reference)
    observed = {(ids.get(edge['from']), ids.get(edge['to'])) for edge in result['model']['relationships']
                if edge['type'] in ('generalization', 'realization') and
                ids.get(edge['from']) in names and ids.get(edge['to']) in names}
    tp = len(observed & expected)
    return dict(tp=tp, fp=len(observed - expected), fn=len(expected - observed),
                precision=round(tp / len(observed), 4) if observed else None,
                recall=round(tp / len(expected), 4), f1=round(2 * tp / (len(expected) + len(observed)), 4),
                missing=sorted(expected - observed), extra=sorted(observed - expected))


def benchmark(args, language, case):
    with tempfile.TemporaryDirectory(prefix='ea-repo-') as temp:
        directory = Path(temp)
        root = directory / 'src'
        files = sources(case, language, args.cache, root, args.light)
        command = [args.java, '-jar', str(args.jar.resolve())]

        def run(*words):
            return measure(command + [str(w) for w in words] + ['--json'], directory)

        model, repeat, project = directory / 'a.json', directory / 'b.json', directory / 'project.qea'
        words = ('analyze', root, '--language', language, '--project-id', 'benchmark-' + language, '--output')
        result, timing = run(*words, model)
        second, _ = run(*words, repeat)
        consistent = model.read_bytes() == repeat.read_bytes() and result == second
        parsed = result['parsedFiles']
        if not consistent or parsed != len(files) or result['files'] != len(files):
            raise ValueError(f'{language} incomplete or inconsistent analysis')
        accuracy = score(result, case['reference'])
        print(language, len(files), accuracy, flush=True)
        _, generation = run('generate', model, args.template.resolve(), project)
        check, _ = run('check', project)
        if not check['valid'] or check['modelCounts']['relationships'] != len(result['model']['relationships']):
            raise ValueError('Invalid project')
        diagnostics = result['diagnostics']
        unresolved = [d for d in diagnostics if 'UNRESOLVED' in d['code'] or 'AMBIGUOUS' in d['code']]
        return dict(language=language, **case, files=len(files), codeLines=code_lines(files, language),
                    parsedFiles=parsed, parseRate=parsed / len(files), symbols=len(result['symbols']),
                    relationships=len(result['model']['relationships']), calls=len(result['calls']),
                    unresolvedDiagnostics=len(unresolved), unresolvedLabels=len({d['message'] for d in unresolved}),
                    diagnosticsCapped=any(d['code'] == 'DIAGNOSTIC_LIMIT' for d in diagnostics),
                    irBytes=model.stat().st_size, consistent=consistent, analyze=timing, generate=generation,
                    projectCheck=check['status'], warnings=check['warningCount'], referenceScore=accuracy)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--java', default='java')
    parser.add_argument('--jar', type=Path, default=ROOT / 'target/ea-generator.jar')
    parser.add_argument('--template', type=Path, default=ROOT / 'target/native-fixtures/blank.qea')
    parser.add_argument('--cache', type=Path, default=ROOT / 'target/benchmark-cache')
    parser.add_argument('--output', type=Path, default=ROOT / 'target/repositories.json')
    parser.add_argument('--light', action='store_true')
    parser.add_argument('--language', choices=CASES)
    args = parser.parse_args()
    if not psutil:
        parser.error('Install psutil to sample the process tree')
    args.cache.mkdir(parents=True, exist_ok=True)
    report = dict(os=platform.platform(), python=platform.python_version(), psutil=psutil.__version__,
                  java=subprocess.check_output([args.java, '-version'], stderr=subprocess.STDOUT).decode().splitlines()[0],
                  mode='light' if args.light else 'full',
                  cases=[benchmark(args, lang, case) for lang, case in CASES.items()
                         if not args.language or args.language == lang])
    args.output.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    if any(row['referenceScore']['f1'] != 1 for row in report['cases']):
        raise SystemExit('Reference relationship regression')


if __name__ == '__main__':
    main()
