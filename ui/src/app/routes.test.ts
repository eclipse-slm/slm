import {createMemoryHistory, createRouter, type RouteRecordRaw} from 'vue-router';
import {describe, expect, it} from 'vitest';
import {defaultRoutes} from './routes';

/** The real routes without their pages. */
const withoutPages = (routes: RouteRecordRaw[]): RouteRecordRaw[] => routes.map(route => ({
  ...route,
  ...(route.component ? {component: {render: () => null}} : {}),
  ...(route.children ? {children: withoutPages(route.children)} : {}),
}) as RouteRecordRaw);

async function open(address: string) {
  const router = createRouter({history: createMemoryHistory(), routes: withoutPages(defaultRoutes)});
  await router.push(address);
  return router.currentRoute.value;
}

describe('address of a service', () => {
  it('has a page for each service', async () => {
    const route = await open('/services/instances/42?tab=changeLog');
    expect([route.name, route.params.id, route.query.tab]).toEqual(['Service', '42', 'changeLog']);
  });

  it('leads older links with the service in the query to its page', async () => {
    expect((await open('/services/instances?service=42')).fullPath).toBe('/services/instances/42');
    expect((await open('/services/instances?service=42&service=43')).fullPath).toBe('/services/instances/42');
  });

  it('keeps the list without a service', async () => {
    expect((await open('/services/instances')).name).toBe('Services');
    expect((await open('/services/instances?service=')).fullPath).toBe('/services/instances?service=');
  });
});
