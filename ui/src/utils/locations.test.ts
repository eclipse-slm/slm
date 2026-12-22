import {describe, expect, it} from 'vitest';
import {flatten, locationTree, pathText} from './locations';

const locations = [
    {id: 'l10', name: 'Line 10', parentId: 'n'},
    {id: 's', name: 'Plant South', parentId: null},
    {id: 'l2', name: 'Line 2', parentId: 'n'},
    {id: 'n', name: 'Plant North'},
    {id: 'x', name: 'Orphan', parentId: 'gone'},
];

describe('locationTree', () => {
    it('sorts by name and keeps children behind their parent', () => {
        expect(flatten(locationTree(locations)).map(pathText)).toEqual([
            'Orphan', 'Plant North', 'Plant North › Line 2', 'Plant North › Line 10', 'Plant South',
        ]);
    });
});
