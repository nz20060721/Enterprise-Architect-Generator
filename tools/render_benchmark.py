"""Cold JAR runs, with sampled peak resident memory. Requires psutil."""
import json
from pathlib import Path
import subprocess
import tempfile
import time
import psutil


def chain(size, index):
    return dict(kind='class', packageName='Bench', diagram=f'Chain {index}',
                elements=[dict(kind='class', id=f'n{i}', name=f'Item {i}') for i in range(size)],
                relationships=[{'type': 'dependency', 'from': f'n{i}', 'to': f'n{i + 1}'} for i in range(size - 1)])


def run(total, split):
    with tempfile.TemporaryDirectory() as temp:
        folder = Path(temp)
        source, out = folder / 'chain.json', folder / 'views'
        per = min(total, 25) if split else total
        diagrams = [chain(per, i) for i in range(total // per)]
        source.write_text(json.dumps(dict(irVersion=1, model='Bench', kind='project', diagrams=diagrams)), 'utf8')
        start = time.perf_counter()
        peak = 0
        with (folder / 'result').open('wb') as f:
            proc = subprocess.Popen(['java', '-Xmx768m', '-jar', 'target/ea-generator.jar', 'render', str(source),
                                     '--output', str(out), '--json', '--timings'], stdout=f)
            process = psutil.Process(proc.pid)
            while proc.poll() is None:
                try:
                    peak = max(peak, process.memory_info().rss)
                except psutil.NoSuchProcess:
                    break
                time.sleep(.01)
            proc.wait()
        elapsed = time.perf_counter() - start
        data = json.loads((folder / 'result').read_bytes())
        if proc.returncode:
            raise RuntimeError(data)
        d = data['result']
        assert total == d['elementCount'] and total - len(diagrams) == d['connectorCount']
        phases = [round(d['nanoseconds'][k] / 1e6, 2) for k in ('layout', 'routing', 'diagnostics')]
        print('|', ' | '.join(map(str, [total, len(diagrams), d['connectorCount'], round(elapsed*1000),
                                         round(peak/1048576, 1), sum(p.stat().st_size for p in out.glob('*.svg')),
                                         *phases])), '|', flush=True)


if __name__ == '__main__':
    for n in (10, 50, 100, 500, 1000):
        run(n, False)
        if n > 25:
            run(n, True)
