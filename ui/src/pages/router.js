import {createRouter, createWebHistory} from 'vue-router';
import {useUserStore} from "@/stores/userStore";
import {defaultRoutes} from "@/app/routes";
import customizeRoutes from "@/customization/customizeRoutes";



export const router = createRouter({
  history: createWebHistory(),
  routes: customizeRoutes(defaultRoutes),
});

// Return-value guard: the next() callback is deprecated since vue-router 5.
router.beforeEach(async (to) => {
  const userStore = useUserStore();
  await userStore.updateStore();

  if (to.meta.developerPermissionRequired) {
    const vendorId = to.params.serviceVendorId;
    if (!userStore.mayManageOfferings || (vendorId && !userStore.mayManageVendor(vendorId))) {
      return '/access_denied';
    }
  } else if (to.meta.adminPermissionRequired) {
    if (!userStore.userRoles.includes('slm-admin')) {
      return '/access_denied';
    }
  }
});

export default router;