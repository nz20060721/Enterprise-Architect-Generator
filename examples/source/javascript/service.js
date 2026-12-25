import { Repository } from './domain.js';

export class Library extends Repository {
    title = 'library';
    find(id) { return this.title; }
}
