"""Isolated syntax adapters. Only the supplied JSON text is parsed."""
import importlib
import json
import posixpath
import re
import sys

LANGUAGE = sys.argv[1]
GRAMMAR = {'csharp': 'c_sharp'}.get(LANGUAGE, LANGUAGE)
KINDS = {
    'class_declaration': 'class', 'class_specifier': 'class', 'struct_specifier': 'class',
    'struct_declaration': 'class', 'struct_item': 'class', 'struct_type': 'class',
    'interface_type': 'interface', 'interface_declaration': 'interface', 'trait_item': 'interface',
    'enum_declaration': 'enum', 'enum_item': 'enum', 'enum_specifier': 'enum',
    'record_declaration': 'record'
}
METHODS = {'method_declaration', 'constructor_declaration', 'function_definition',
           'method_elem', 'function_item', 'function_signature_item'}
FIELDS = {'field_declaration', 'property_declaration', 'enum_constant', 'enum_member_declaration',
          'enum_variant', 'enumerator'}


def text(node):
    return node.text.decode('utf-8') if node else ''


def field(node, name):
    return node.child_by_field_name(name)


def children(node, *kinds):
    return [child for child in node.named_children if child.type in kinds]


def member(node, name, hint):
    return dict(name=name, type=hint or 'unknown', line=node.start_point.row + 1)


def target(hint):
    return re.sub(r'^(?:const\s+|mut\s+|[*&]\s*)+', '', hint).rstrip('*&').strip().replace('::', '.')


def behavior(body, receiver):
    events = []

    def emit(node, kind, name, **extra):
        events.append(dict(kind=kind, name=name, line=node.start_point.row + 1, **extra))

    def visit(node):
        if not node:
            return
        kind = node.type
        if kind in ('if_statement', 'if_expression', 'while_statement', 'while_expression',
                    'for_statement', 'for_expression', 'enhanced_for_statement'):
            visit(field(node, 'initializer'))
            condition = field(node, 'condition')
            visit(condition)
            emit(node, 'if' if kind.startswith('if') else 'loop', text(condition) or 'condition')
            visit(field(node, 'consequence') or field(node, 'body'))
            visit(field(node, 'update'))
            alternative = field(node, 'alternative')
            if alternative:
                emit(node, 'else', 'else')
                visit(alternative)
            emit(node, 'end', 'end')
        elif kind in ('lambda_expression', 'closure_expression', 'func_literal', 'try_statement',
                      'switch_statement', 'switch_expression', 'match_expression', 'break_statement',
                      'continue_statement', 'throw_statement', 'do_statement', 'conditional_expression',
                      'ternary_expression', 'macro_invocation', 'expression_switch_statement', 'defer_statement'):
            emit(node, 'unsupported', kind)
        elif kind in ('call_expression', 'method_invocation', 'invocation_expression'):
            args = field(node, 'arguments')
            visit(args)
            if kind == 'method_invocation':
                obj, name = text(field(node, 'object')), text(field(node, 'name'))
            else:
                function = text(field(node, 'function')).replace('->', '.').replace('::', '.')
                obj, _, name = function.rpartition('.')
            if receiver and (obj == receiver or obj.startswith(receiver + '.')):
                obj = 'self' + obj[len(receiver):]
            emit(node, 'call', name, receiver=obj, arity=len(args.named_children) if args else -1)
        else:
            for child in node.named_children:
                visit(child)
            if kind in ('return_statement', 'return_expression'):
                emit(node, 'return', 'return')
            elif kind in ('assignment_expression', 'assignment_statement'):
                emit(node, 'action', text(field(node, 'left')) or 'assign')

    visit(body)
    return events


class Adapter:
    def __init__(self, parser, inputs):
        self.units = []
        self.types = {}
        self.pending = []
        self.diagnostics = []
        for source in inputs:
            root = parser.parse(source['text'].encode('utf-8')).root_node
            if root.has_error:
                raise ValueError('Syntax error in ' + source['path'])
            self.parse(source['path'], root)
        for unit, node, module in self.pending:
            self.attach(unit, node, module)

    def warn(self, unit, node, msg):
        self.diagnostics.append(dict(code='UNSUPPORTED_SOURCE', message=msg, path=unit['path'],
                                     line=node.start_point.row + 1))

    def parse(self, path, root):
        module = posixpath.splitext(path)[0].replace('/', '.') if LANGUAGE == 'rust' else 'default-package'
        for child in root.named_children:
            if child.type in ('package_declaration', 'package_clause', 'file_scoped_namespace_declaration'):
                module = text(field(child, 'name') or child.named_children[0])
        if LANGUAGE == 'go' and posixpath.dirname(path):
            module = posixpath.dirname(path).replace('/', '.') + '.' + module
        unit = dict(path=path, module=module, imports={}, moduleImports=[], types=[])
        self.units.append(unit)
        self.declarations(unit, root, module)

    def declarations(self, unit, body, module):
        for node in body.named_children:
            tag = node.type
            if tag in ('namespace_definition', 'namespace_declaration', 'mod_item'):
                name = text(field(node, 'name')).replace('::', '.')
                if field(node, 'body'):
                    self.declarations(unit, field(node, 'body'), name if module == 'default-package' else module + '.' + name)
            elif tag in ('type_declaration', 'declaration_list'):
                self.declarations(unit, node, module)
            elif tag == 'type_spec':
                self.classifier(unit, field(node, 'type'), module, text(field(node, 'name')))
            elif tag in KINDS:
                self.classifier(unit, node, module, text(field(node, 'name')))
            elif tag in ('impl_item', 'method_declaration', 'function_definition'):
                self.pending.append((unit, node, module))
            elif tag in ('import_declaration', 'using_directive', 'use_declaration', 'preproc_include'):
                name = text(node.named_children[-1]).replace('::', '.').strip('"<>')
                unit['moduleImports'].append(name)
                if LANGUAGE in ('java', 'rust') and not name.endswith('.*'):
                    unit['imports'][name.split('.')[-1]] = name
            elif tag in ('function_item', 'function_declaration'):
                self.warn(unit, node, 'Free function outside a classifier: ' + text(field(node, 'name')))

    def classifier(self, unit, node, module, name):
        body = field(node, 'body') or next(iter(children(node, 'field_declaration_list')), None)
        if not name or node.type not in KINDS or (not body and node.type != 'interface_type'):
            return
        symbol = module + '.' + name
        item = dict(name=name, symbol=symbol, kind=KINDS[node.type], abstract=bool(children(node, 'abstract_modifier')), line=node.start_point.row + 1,
                    attributes=[], operations=[], refs=[])
        unit['types'].append(item)
        self.types[symbol] = item
        for base in children(node, 'base_list', 'base_class_clause', 'superclass', 'super_interfaces', 'extends_interfaces'):
            for parent in base.named_children:
                if parent.type == 'access_specifier':
                    continue
                for hint in parent.named_children if parent.type == 'type_list' else [parent]:
                    self.ref(item, target(text(hint)), 'realization' if base.type == 'super_interfaces' else 'generalization')
        if item['kind'] == 'record' and field(node, 'parameters'):
            for param in field(node, 'parameters').named_children:
                self.attribute(item, param, text(field(param, 'name')), text(field(param, 'type')))
        for child in (body or node).named_children:
            if child.type in KINDS:
                self.classifier(unit, child, symbol, text(field(child, 'name')))
            elif child.type in METHODS or child.type == 'field_declaration' and children(child, 'function_declarator'):
                self.method(item, child)
            elif child.type in FIELDS:
                self.fields(item, child)

    def ref(self, item, name, kind='dependency'):
        if name and re.fullmatch(r'[\w.]+', name):
            item['refs'].append(dict(kind=kind, target=name))

    def attribute(self, item, node, name, hint):
        if name:
            item['attributes'].append(member(node, name, hint))
            self.ref(item, target(hint))

    def fields(self, item, node):
        if item['kind'] == 'enum':
            name = text(field(node, 'name') or node.named_children[0])
            self.attribute(item, node, name, item['name'])
            return
        decl = next(iter(children(node, 'variable_declaration')), node)
        hint = text(field(decl, 'type'))
        names = children(decl, 'variable_declarator') or decl.children_by_field_name('name') or decl.children_by_field_name('declarator')
        for identifier in names:
            name = text(field(identifier, 'name') or identifier).lstrip('*&')
            self.attribute(item, node, name, hint)

    def method(self, item, node, receiver=''):
        decl = field(node, 'declarator') or node
        name = text(field(decl, 'name') or field(decl, 'declarator')).split('::')[-1]
        if not name:
            return
        hint = text(field(node, 'returns') or field(node, 'return_type') or field(node, 'result') or field(node, 'type')) or 'void'
        operation = member(node, name, hint)
        operation['parameters'] = []
        self.ref(item, target(hint))
        params = field(decl, 'parameters')
        for param in params.named_children if params else []:
            if param.type == 'self_parameter':
                continue
            hint = text(field(param, 'type'))
            names = param.children_by_field_name('name') or [field(param, 'pattern') or field(param, 'declarator')]
            for identifier in names:
                pname = text(identifier).lstrip('*&') or 'arg' + str(len(operation['parameters']))
                operation['parameters'].append(member(param, pname, hint))
                self.ref(item, target(hint))
        operation['flow'] = behavior(field(node, 'body'), receiver)
        item['operations'].append(operation)

    def attach(self, unit, node, module):
        receiver = ''
        if node.type == 'impl_item':
            name = text(field(node, 'type'))
        elif node.type == 'method_declaration':
            param = field(node, 'receiver').named_children[0]
            name = target(text(field(param, 'type')))
            receiver = text(field(param, 'name'))
        else:
            decl = field(node, 'declarator')
            name = text(field(decl, 'declarator')).rpartition('::')[0]
        item = self.types.get(module + '.' + name)
        if not item:
            self.warn(unit, node, 'Unresolved method owner: ' + name)
            return
        if node.type == 'impl_item':
            self.ref(item, text(field(node, 'trait')), 'realization')
            for child in children(field(node, 'body'), 'function_item'):
                self.method(item, child)
        else:
            self.method(item, node, receiver)


def main():
    try:
        from tree_sitter import Language, Parser
        grammar = importlib.import_module('tree_sitter_' + GRAMMAR)
    except ImportError:
        return dict(missing='Install trusted tree-sitter and tree-sitter-' + GRAMMAR.replace('_', '-') + ' in EA_GENERATOR_PYTHON.')
    parser = Parser(Language(grammar.language()))
    try:
        adapter = Adapter(parser, json.loads(sys.stdin.buffer.read()))
        return dict(units=adapter.units, diagnostics=adapter.diagnostics)
    except (ValueError, RecursionError, IndexError, AttributeError) as error:
        return dict(error='Unsupported syntax or depth: ' + str(error))


sys.stdout.buffer.write(json.dumps(main(), ensure_ascii=False).encode('utf-8'))
