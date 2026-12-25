from abc import ABC, abstractmethod


class Repository(ABC):
    @abstractmethod
    def find(self, identifier: int) -> str:
        raise NotImplementedError
