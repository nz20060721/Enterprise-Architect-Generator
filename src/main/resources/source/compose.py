"""Read explicit service/image/dependency declarations without interpolation or file access."""
import json
import sys
import yaml


class Loader(yaml.SafeLoader):
    def compose_node(self, parent, index):
        if self.check_event(yaml.AliasEvent):
            raise ValueError('Aliases are unsupported')
        return super().compose_node(parent, index)

    def construct_mapping(self, node, deep=False):
        result = super().construct_mapping(node, deep)
        if len(result) != len(node.value):
            raise ValueError('Duplicate keys or merge keys')
        return result


def parse(source):
    config = yaml.load(source['text'], Loader=Loader)
    services = config.get('services') if isinstance(config, dict) else None
    if not isinstance(services, dict) or len(services) > 100:
        raise ValueError('Expected up to 100 services')
    result = []
    for name, service in services.items():
        if not isinstance(name, str) or not isinstance(service, dict):
            raise ValueError('Invalid service')
        dependencies = service.get('depends_on', [])
        if not isinstance(dependencies, (list, dict)) or not all(isinstance(d, str) for d in dependencies):
            raise ValueError('Invalid depends_on')
        image = service.get('image')
        if not image and 'build' in service:
            build = service['build']
            context = build.get('context', '.') if isinstance(build, dict) else build
            if isinstance(context, str):
                image = 'build ' + context
        result.append(dict(name=name, image=image if isinstance(image, str) else '', dependencies=list(dependencies)))
    return dict(path=source['path'], services=result)


def main():
    manifests, diagnostics = [], []
    for source in json.loads(sys.stdin.buffer.read()):
        try:
            manifests.append(parse(source))
        except (yaml.YAMLError, ValueError, TypeError, RecursionError):
            diagnostics.append(dict(code='UNSUPPORTED_COMPOSE', path=source['path'], line=0,
                                    message='Invalid or unsupported Compose configuration'))
    return dict(manifests=manifests, diagnostics=diagnostics)


sys.stdout.buffer.write(json.dumps(main(), ensure_ascii=False).encode('utf-8'))
