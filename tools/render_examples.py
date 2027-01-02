"""Build public examples from the shaded JAR, using temporary files only by default."""
import argparse
import json
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET


def cli(*args):
    result = subprocess.run(['java', '-jar', 'target/ea-generator.jar', *map(str, args), '--json'],
                            capture_output=True)
    reply = json.loads(result.stdout)
    if result.returncode:
        raise RuntimeError(reply)
    return reply['result']


def self_views(work):
    source = work / 'source.json'
    cli('analyze', 'src/main/java', '--language', 'java', '--output', source)
    model = json.loads(source.read_bytes())
    names = {e['id']: e['name'] for e in model['elements']}
    elements = {e['name']: e for e in model['elements'] if e['kind'] in ('class', 'interface', 'record')}
    edges = {(names[e['from']], names[e['to']]) for e in model['relationships'] if e['type'] == 'dependency'}
    diagrams = []

    def view(title, kind, nodes, connections):
        parts = []
        for name in nodes:
            item = dict(id=name, name=name, kind=kind)
            if kind == 'class':
                raw = elements[name]
                item['kind'] = raw['kind']
                # A readable public projection. Keep the original types and parameter names.
                for key in ('attributes', 'operations'):
                    members = raw.get(key) or []
                    if members:
                        item[key] = [dict(name=m['name'], type=m['type'], **(
                            dict(parameters=[dict(name=p['name'], type=p['type']) for p in m['parameters']])
                            if m.get('parameters') else {})) for m in members[:3]]
            parts.append(item)
        diagrams.append(dict(kind=kind, packageName='EA Generator', diagram=title, elements=parts,
                             relationships=[{'from': a, 'to': b, 'type': 'dependency'}
                                            for a, b in sorted(connections) if a in nodes and b in nodes and a != b]))

    groups = {'CLI': ['Main', 'McpServer'], 'Source': ['SourceAnalyzer', 'SourceSync'],
              'Model': ['UmlModel', 'SharedModel', 'ModelInput'], 'Storage': ['SharedRepository', 'ProjectSnapshot'],
              'Rendering': ['RenderInput', 'RenderDiagram', 'RenderCommand', 'RenderScene', 'RenderSvg']}
    group = {name: key for key, members in groups.items() for name in members}
    view('Architecture', 'component', list(groups), {(group[a], group[b]) for a, b in edges if a in group and b in group})
    view('Core dependencies', 'component', ['Main', 'SharedRepository', 'ModelInput', 'SourceAnalyzer', 'UmlModel',
                                            'ProjectSnapshot'], edges)
    view('Renderer · selected members', 'class', ['RenderInput', 'RenderScene', 'RenderDiagram', 'RenderSvg',
                                                 'RenderPrint', 'RenderRouting'], edges)
    view('Repositories · selected members', 'class', ['SqliteRepository', 'SharedRepository', 'ProjectSnapshot',
                                                    'RepositoryModel', 'UmlModel'], edges)
    # The Java analyzer cannot infer the cross-process Python and JSON-RPC boundary.
    assert 'self.engine.run(command,' in Path('python/ea_generator/sdk.py').read_text('utf8')
    for cls, text in [('McpServer', 'Main.run('), ('Main', 'RenderCommand.run('), ('RenderCommand', 'new RenderDiagram(')]:
        assert cls in elements and text in Path('src/main/java/io/eagenerator', cls + '.java').read_text('utf8')
    view('Verified call sites', 'component', ['Python SDK', 'McpServer', 'Main', 'RenderCommand', 'RenderDiagram'],
         {('Python SDK', 'Main'), ('McpServer', 'Main'), ('Main', 'RenderCommand'), ('RenderCommand', 'RenderDiagram')})
    projection = work / 'views.json'
    # Give every projected occurrence a distinct definition to keep class and component views separate.
    subset = dict(irVersion=2, kind='project', projectId='self', model='EA Generator',
                  packages=[dict(id='src', name='EA Generator')], elements=[], relationships=[], diagrams=[])
    for index, diagram in enumerate(diagrams):
        prefix = f'v{index}-'
        view_data = dict(id=prefix+'view', name=diagram['diagram'], kind=diagram['kind'], packageId='src',
                         placements=[], relationships=[])
        for part in diagram['elements']:
            part.update(id=prefix+part['id'], packageId='src')
            for i, m in enumerate(part.get('attributes', []) + part.get('operations', [])):
                m['id'] = part['id'] + f'-member{i}'
                for k, param in enumerate(m.get('parameters', [])):
                    param['id'] = m['id'] + f'-param{k}'
            view_data['placements'].append(dict(element=part['id']))
            subset['elements'].append(part)
        for i, edge in enumerate(diagram['relationships']):
            edge['id'] = prefix + f'edge{i}'
            for endpoint in ('from', 'to'):
                edge[endpoint] = prefix + edge[endpoint]
            subset['relationships'].append(edge)
            view_data['relationships'].append(edge['id'])
        subset['diagrams'].append(view_data)
    projection.write_text(json.dumps(subset), 'utf8')
    cli('render', projection, '--output', work / 'self')
    cli('render', projection, '--output', work / 'self.html')
    return len(model['elements']), len(model['diagrams'])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--publish-examples', action='store_true', help='Explicitly refresh tracked SVGs')
    args = parser.parse_args()
    pom = ET.parse("pom.xml")
    notices = Path("THIRD-PARTY-NOTICES.txt").read_text("utf8")
    for dependency in pom.findall("./{*}dependencies/{*}dependency"):
        if dependency.findtext("{*}scope") != "test":
            name = dependency.findtext("{*}groupId") + ":" + dependency.findtext("{*}artifactId")
            if name not in notices:
                raise SystemExit("Missing third-party notice for " + name)
    with TemporaryDirectory(dir='target') as directory:
        work = Path(directory)
        report = cli('render', 'examples/dealership-service.json', '--output', work / 'gallery')
        print('Self graph (elements, views)', self_views(work))
        for sub, keys in [('gallery', [d['kind'] for d in report['diagrams']]),
                          ('self', ['architecture', 'core', 'renderer', 'database', 'entrypoints'])]:
            for i, key in enumerate(keys, 1):
                svg = work / sub / f'diagram-{i}.svg'
                expected = Path('docs/rendered', key + '.svg')
                assert ET.parse(svg).getroot().attrib['viewBox']
                if args.publish_examples:
                    expected.parent.mkdir(exist_ok=True, parents=True)
                    shutil.copyfile(svg, expected)
                elif svg.read_text('utf8') != expected.read_text('utf8'):
                    raise SystemExit(f'Review generated geometry in {expected} before refreshing.')
        if args.publish_examples:
            shutil.copyfile(work / 'self.html', 'target/self.html')


if __name__ == '__main__':
    main()
