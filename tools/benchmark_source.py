"""Measure end-to-end CLI process wall time and sampled process-tree RSS (optional psutil)."""
import argparse
import json
import os
import platform
import statistics
import subprocess
import tempfile
import time
from pathlib import Path

try:
    import psutil
except ImportError:
    psutil = None

ROOT = Path(__file__).resolve().parents[1]


def measure(command, directory):
    start = time.perf_counter()
    peak = None
    result = directory / 'stdout.json'
    error = directory / 'stderr.txt'
    with result.open('wb') as out, error.open('wb') as err:
        process = subprocess.Popen(command, stdout=out, stderr=err)
        while process.poll() is None:
            if psutil:
                try:
                    parent = psutil.Process(process.pid)
                    rss = parent.memory_info().rss
                    for child in parent.children(recursive=True):
                        try:
                            rss += child.memory_info().rss
                        except psutil.Error:
                            pass
                    peak = max(peak or 0, rss)
                except psutil.Error:
                    pass
            if time.perf_counter() - start > 180:
                process.kill()
                process.wait()
                raise RuntimeError('Benchmark command timed out.')
            time.sleep(0.02)
    elapsed = time.perf_counter() - start
    if process.returncode:
        raise RuntimeError('Backend failed: ' + result.read_text(encoding='utf-8', errors='replace')[:1000] + error.read_text(encoding='utf-8', errors='replace')[:500])
    return json.loads(result.read_text(encoding='utf-8'))['result'], {'wallSeconds': round(elapsed, 3), 'sampledPeakRssBytes': peak}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--java', required=True, type=Path)
    parser.add_argument('--jar', type=Path, default=ROOT / 'target/ea-generator.jar')
    parser.add_argument('--template', type=Path, required=True)
    parser.add_argument('--runs', type=int, default=3)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if not 1 <= args.runs <= 10:
        raise SystemExit('runs must be 1..10')
    command = [str(args.java.resolve()), '-jar', str(args.jar.resolve())]
    records = []
    with tempfile.TemporaryDirectory(prefix='ea-benchmark-') as temp:
        directory = Path(temp)
        for i in range(args.runs):
            model, output = directory / ('model-%d.json' % i), directory / ('project-%d.qea' % i)
            result, analyze = measure(command + ['analyze', str(ROOT / 'src/main/java'), '--language', 'java', '--project-id', 'ea-generator-self', '--output', str(model), '--json'], directory)
            _, generate = measure(command + ['generate', str(model), '--template', str(args.template.resolve()), '--output', str(output), '--json'], directory)
            query, inspect = measure(command + ['query', str(output), '--json'], directory)
            _, startup = measure(command + ['capabilities', '--json'], directory)
            assert len(query['model']['elements']) == len(result['model']['elements'])
            assert len(query['model']['relationships']) == len(result['model']['relationships'])
            records.append({'run': i + 1, 'files': result['files'], 'bytes': result['bytes'],
                            'elements': len(result['model']['elements']), 'relationships': len(result['model']['relationships']),
                            'diagrams': len(result['model']['diagrams']), 'diagnostics': len(result['diagnostics']),
                            'analyze': analyze, 'generate': generate, 'query': inspect, 'capabilities': startup})
    report = {'environment': {'os': platform.system(), 'release': platform.release(), 'arch': platform.machine(),
                              'logicalCpuCount': os.cpu_count(), 'processor': platform.processor(), 'python': platform.python_version(),
                              'memoryBytes': psutil.virtual_memory().total if psutil else None,
                              'javaVersion': subprocess.check_output([str(args.java.resolve()), '-version'], stderr=subprocess.STDOUT).decode('utf-8', 'replace').splitlines()[0]},
              'input': 'src/main/java', 'backend': 'JAR, fresh process per command', 'template': 'user-supplied or synthetic SQLite',
              'sampling': '20ms process-tree RSS, may miss transient peaks; null if psutil unavailable', 'runs': records,
              'medianWallSeconds': {step: statistics.median(row[step]['wallSeconds'] for row in records) for step in ('analyze', 'generate', 'query', 'capabilities')}}
    args.output.write_text(json.dumps(report, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2, ensure_ascii=True))


if __name__ == '__main__':
    main()
