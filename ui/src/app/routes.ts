import type {RouteLocationNormalized, RouteLocationRaw, RouteRecordRaw} from 'vue-router';

/** Older links name the service in the query of the list (?service=<id>): they lead to its page. */
export function redirectToService({query}: Pick<RouteLocationNormalized, 'query'>): RouteLocationRaw | true {
  const id = [query.service].flat()[0];
  return id ? {name: 'Service', params: {id}} : true;
}

export const defaultRoutes: RouteRecordRaw[] = [
  {
    path: '/',
    redirect: '/dashboard'
  },
  {
    path: '/',
    component: () => import('@/pages/IndexPage.vue'),
    children: [
      // Dashboard
      {
        name: 'Dashboard',
        path: '/dashboard',
        component: () => import('@/pages/DashboardPage.vue'),
      },
      // Error Pages
      {
        name: 'Access Denied',
        path: '/access_denied',
        component: () => import('@/pages/AccessDeniedPage.vue'),
      },
      // Unknown address: the router prefers every other route, also those of an extension
      {
        name: 'Not Found',
        path: '/:pathMatch(.*)*',
        component: () => import('@/pages/NotFoundPage.vue'),
      },
      // Default Pages
      {
        name: 'User Profile',
        path: '/user',
        component: () => import('@/pages/UserProfilePage.vue'),
      },
      {
        name: 'About',
        path: '/about',
        component: () => import('@/pages/AboutPage.vue'),
      },
      // Notifications
      {
        name: 'Notifications',
        path: '/notifications',
        component: () => import('@/pages/NotificationsPage.vue'),
      },
      // Jobs
      {
        name: 'Jobs',
        path: '/jobs',
        component: () => import('@/pages/JobsPage.vue'),
      },
      {
        name: 'Job Details',
        path: '/jobs/:id',
        component: () => import('@/pages/JobDetailPage.vue'),
      },
      // Discovery
      {
        name: 'Discovery Inbox',
        path: '/discovery/inbox',
        component: () => import('@/pages/DiscoveryInboxPage.vue'),
      },
      {
        name: 'Discovery Jobs',
        path: '/discovery/jobs',
        component: () => import('@/pages/DiscoveryJobsPage.vue'),
      },
      {
        name: 'Discovery Drivers',
        path: '/discovery/drivers',
        component: () => import('@/pages/DiscoveryDriversPage.vue'),
      },
      // Resources
      {
        name: 'Resource Instances',
        path: '/resources/instances',
        component: () => import('@/pages/ResourceInstancesPage.vue'),
      },
      {
        name: 'Resource Instance',
        path: '/resources/instances/:id',
        component: () => import('@/pages/DeviceDetailPage.vue'),
      },
      {
        name: 'Resource Types',
        path: '/resources/types',
        component: () => import('@/pages/ResourceTypesPage.vue'),
      },
      // Clusters
      {
        name: 'Clusters',
        path: '/clusters',
        component: () => import('@/pages/ClustersPage.vue'),
      },
      // Provider
      {
        name: 'Provider',
        path: '/provider',
        component: () => import('@/pages/ProviderPage.vue'),
      },
      // Service Offerings
      {
        name: 'Service Offerings',
        path: '/services/offerings',
        component: () => import('@/pages/ServiceOfferingsPage.vue'),
      },
      {
        name: 'Service Offering Details',
        path: '/services/offerings/:serviceOfferingId',
        component: () => import('@/pages/ServiceOfferingDetailsPage.vue'),
        props: true,
      },
      {
        name: 'Order Service Offering',
        path: '/services/offerings/:serviceOfferingId/versions/:serviceOfferingVersionId/order',
        component: () => import('@/pages/ServiceOfferingOrderPage.vue'),
        props: true,
      },
      // Service Vendors
      {
        name: 'Service Vendor',
        path: '/services/vendors/:serviceVendorId?',
        component: () => import('@/pages/ServiceVendorPage.vue'),
        meta: { developerPermissionRequired: true },
        props: route => ({
          serviceVendorId: route.params.serviceVendorId,
        }),
      },
      {
        name: 'Create Service Offering',
        path: '/services/vendors/:serviceVendorId/offerings',
        component: () => import('@/pages/ServiceOfferingCreateOrEditPage.vue'),
        meta: { developerPermissionRequired: true },
        props: route => ({
          editMode: false,
          serviceVendorId: route.params.serviceVendorId,
          creationType: route.query.creationType
        }),
      },
      {
        name: 'Edit Service Offering',
        path: '/services/vendors/:serviceVendorId/offerings/:serviceOfferingId',
        component: () => import('@/pages/ServiceOfferingCreateOrEditPage.vue'),
        meta: { developerPermissionRequired: true },
        props: route => ({
          editMode: true,
          serviceVendorId: route.params.serviceVendorId,
          serviceOfferingId: route.params.serviceOfferingId,
          creationType: 'manual'
        }),
      },
      {
        name: 'Create Service Offering Version',
        path: '/services/vendors/:serviceVendorId/offerings/:serviceOfferingId/versions',
        component: () => import('@/pages/ServiceOfferingVersionCreateOrEditPage.vue'),
        meta: { developerPermissionRequired: true },
        props: route => ({
          editMode: false,
          serviceVendorId: route.params.serviceVendorId,
          serviceOfferingId: route.params.serviceOfferingId,
        }),
      },
      {
        name: 'Edit Service Offering Version',
        path: '/services/vendors/:serviceVendorId/offerings/:serviceOfferingId/versions/:serviceOfferingVersionId',
        component: () => import('@/pages/ServiceOfferingVersionCreateOrEditPage.vue'),
        meta: { developerPermissionRequired: true },
        props: route => ({
          editMode: true,
          serviceVendorId: route.params.serviceVendorId,
          serviceOfferingId: route.params.serviceOfferingId,
          serviceOfferingVersionId: route.params.serviceOfferingVersionId,
        }),
      },
      // Service Instances
      {
        name: 'Services',
        path: '/services/instances',
        component: () => import('@/pages/ServiceInstancesPage.vue'),
        beforeEnter: redirectToService,
      },
      {
        name: 'Service',
        path: '/services/instances/:id',
        component: () => import('@/pages/ServiceInstanceDetailPage.vue'),
        props: true,
      },
      // Service Rollouts (fleet update / rollback)
      {
        name: 'ServiceRollouts',
        path: '/services/rollouts',
        component: () => import('@/pages/ServiceRolloutsPage.vue'),
      },
      {
        name: 'ServiceRollout',
        path: '/services/rollouts/:serviceRolloutId',
        component: () => import('@/pages/ServiceRolloutDetailPage.vue'),
        props: true,
      },
      // Autonomy Policies
      {
        name: 'Autonomy Policies',
        path: '/services/autonomy-policies',
        component: () => import('@/pages/AutonomyPoliciesPage.vue'),
      },
      // Change Requests
      {
        name: 'Change Requests',
        path: '/change-requests',
        component: () => import('@/pages/ChangeRequestsPage.vue'),
      },
      {
        name: 'Change Request Details',
        path: '/change-requests/:id',
        component: () => import('@/pages/ChangeRequestDetailPage.vue'),
      },
      // Admin
      {
        name: 'Admin',
        path: '/admin',
        component: () => import('@/pages/AdminPage.vue'),
        meta: { adminPermissionRequired: true },
      },
      {
        name: 'AdminComponents',
        path: '/admin/components',
        component: () => import('@/pages/AdminComponentsPage.vue'),
        meta: { adminPermissionRequired: true },
      },
      {
        name: 'AdminServiceCategories',
        path: '/admin/service-categories',
        component: () => import('@/pages/AdminServiceCategoriesPage.vue'),
        meta: { adminPermissionRequired: true },
      },
      {
        name: 'AdminServiceVendors',
        path: '/admin/service-vendors',
        component: () => import('@/pages/AdminServiceVendorsPage.vue'),
        meta: { adminPermissionRequired: true },
      },
      {
        name: 'AdminCapabilities',
        path: '/admin/capabilities',
        component: () => import('@/pages/AdminCapabilitiesPage.vue'),
        meta: { adminPermissionRequired: true },
      },
      {
        name: 'AdminProfilers',
        path: '/admin/profilers',
        component: () => import('@/pages/AdminProfilersPage.vue'),
        meta: { adminPermissionRequired: true },
      },
      {
        name: 'AdminProductionWindows',
        path: '/admin/production-windows',
        component: () => import('@/pages/AdminProductionWindowsPage.vue'),
        meta: { adminPermissionRequired: true },
      },
      {
        name: 'AdminAnsibleService',
        path: '/admin/ansible-service',
        component: () => import('@/pages/AdminAnsibleServicePage.vue'),
        meta: { adminPermissionRequired: true },
      },
      {
        name: 'AdminChangeManagement',
        path: '/admin/change-management',
        component: () => import('@/pages/AdminChangeManagementPage.vue'),
        meta: { adminPermissionRequired: true },
      },
      {
        name: 'AdminUsers',
        path: '/admin/users',
        component: () => import('@/pages/AdminUsersPage.vue'),
        meta: { adminPermissionRequired: true },
      },
    ],
  }
];
