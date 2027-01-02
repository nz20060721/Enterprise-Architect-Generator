import os
import tempfile
import unittest
import warnings
from pathlib import Path

from ea_generator import Engine, EngineError, Project, __version__

ROOT = Path(__file__).resolve().parents[2]


class SDKTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.jar = ROOT / 'target/ea-generator.jar'
        native = os.environ.get('EA_GENERATOR_NATIVE')
        with warnings.catch_warnings(record=True) as emitted:
            warnings.simplefilter('always')
            cls.engine = Engine(executable=native, jar=cls.jar, prefer_native=bool(native))
            if native:
                assert cls.engine.backend == 'native'
            else:
                assert any('JVM' in str(w.message) for w in emitted)

    def test_render(self):
        project = Project.from_json(ROOT / 'examples/dealership-service.json', self.engine)
        self.assertEqual(7, project.render_check()['diagramCount'])
        with tempfile.TemporaryDirectory() as directory:
            out = Path(directory) / '预览 文件.html'
            project.render(out, theme='dark')
            self.assertEqual(7, out.read_text('utf8').count('<svg'))
            with self.assertRaises(EngineError) as error:
                project.render(out)
            self.assertEqual('OUTPUT_EXISTS', error.exception.code)

    def test_version_and_protocol(self):
        caps = self.engine.capabilities()
        self.assertEqual(__version__, caps['version'])
        self.assertEqual(caps['contract'], self.engine.run('capabilities', '--schema')['schema']['x-ea-contract'])
        self.assertEqual(caps['support']['runtime'], 'Experimental' if self.engine.backend == 'native' else 'Stable')
        self.assertEqual(caps['support']['formats']['eap']['fieldPatch'], 'Unsupported')
        self.assertTrue(caps['sourceAnalysis']['languages']['python']['available'])
        with self.assertRaises(EngineError) as raised:
            self.engine.run('validate', ROOT / 'no-such-model.json')
        self.assertEqual('IO_ERROR', raised.exception.code)
        self.assertEqual(1, raised.exception.exit_code)

    def test_source_to_three_database_formats(self):
        project = Project.from_source(ROOT / 'examples/source/python', 'python', self.engine, project_id='sdk-test')
        self.assertEqual(2, project.validate()['model']['irVersion'])
        self.assertTrue(project.analysis['symbols'])
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for ext in ('eap', 'qea', 'qeax'):
                target = root / ('中文 项目.' + ext)
                base = ROOT / 'target/native-fixtures' / ('blank.eapx' if ext == 'eap' else 'blank.qea')
                project.generate(base, target)
                opened = Project.open(target, self.engine)
                diagram = opened.list_diagrams()['diagrams'][0]['id']
                svg = root / ('中文 预览 ' + ext + '.svg')
                opened.render(svg, diagram_id=diagram)
                self.assertIn('<svg', svg.read_text('utf8'))
                self.assertEqual('preserve', opened.render_check()['strategy'])
                stored = self.engine.export(target)
                self.assertIn('图书馆', [e['name'] for e in stored['elements']])
                check = self.engine.check(target)
                self.assertTrue(check['valid'])
                self.assertIn(check['status'], ('pass', 'warning'))
                self.assertEqual(check['warningCount'], len(check['layoutIssues']))
                self.assertEqual(ext, self.engine.inspect(target)['format'])
                with self.assertRaises(EngineError) as raised:
                    project.generate(base, target)
                self.assertEqual('OUTPUT_EXISTS', raised.exception.code)
            model = root / 'model.json'
            project.save(model)
            self.assertEqual(project.model, Project.from_json(model, self.engine).model)
            with self.assertRaises(FileExistsError):
                project.save(model)

    def test_explicit_jar_fallback(self):
        with warnings.catch_warnings(record=True) as emitted:
            warnings.simplefilter('always')
            engine = Engine(jar=self.jar, prefer_native=False)
        self.assertEqual('jar', engine.backend)
        self.assertTrue(any('JVM' in str(w.message) for w in emitted))

    def test_missing_executable_is_not_silently_downloaded(self):
        with self.assertRaises(EngineError) as raised:
            Engine(executable=ROOT / 'does-not-exist-native', jar=self.jar)
        self.assertEqual('BACKEND_NOT_FOUND', raised.exception.code)


if __name__ == '__main__':
    unittest.main()
