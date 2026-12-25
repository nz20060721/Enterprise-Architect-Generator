from domain import Repository


class 图书馆(Repository):
    title: str

    def __init__(self, title: str):
        self.title = title

    def find(self, identifier: int) -> str:
        return self.title
