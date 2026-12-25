import { Repository } from './domain';

export class Library implements Repository {
    constructor(private title: string) {}
    find(id: number): string { return this.title; }
}
