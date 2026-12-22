# Step 3: Create service category and service vendor

Since your device is now ready for service deployment, we need to create a service offering that can be deployed on your 
device. Therefore, we need to create a service category and a service vendor under **Admin**. In case you do not 
see **Admin** in the menu on the left:

![first-steps-step3-activated-admin-section](/img/figures/first-steps/first-steps-step3-activated-admin-section.png)

...please follow the instructions in the [next section](#make-default-user-an-admin) to make the default user an admin 
first. Otherwise, continue with the instructions in this [section](#create-service-vendor).

## Make default user an admin

::: tip
With the default installer configuration the user `fabos` is already created as admin. This section is only needed
if you use another user or an older installation.
:::

If you do not see **Admin** in the menu on the left, you need to make the default user `fabos` an 
admin first. To do so, you have to log into SLM's keycloak instance (e.g. https://myhost.local/auth) with the default 
credentials (`admin` / `password`):

![first-steps-step3-login-keycloak](/img/figures/first-steps/first-steps-step3-login-keycloak.png)

:::info GO TO
Manage realms
:::

...and select the `fabos` realm:

![first-steps-step3-select-keycloak-realm](/img/figures/first-steps/first-steps-step3-select-keycloak-realm.png)

:::info GO TO
Users
:::

... and select the user `fabos`:

![first-steps-step3-select-fabos-user](/img/figures/first-steps/first-steps-step3-select-fabos-user.png)

::: info GO TO
Assign role > realm roles
:::

... select `slm-admin` and confirm with `Assign`:

![first-steps-step3-assign-admin-role](/img/figures/first-steps/first-steps-step3-assign-admin-role.png)

Log out from Keycloak:

![first-steps-step3-logout-keycloak](/img/figures/first-steps/first-steps-step3-logout-keycloak.png)

## Create Service Vendor

:::info GO TO
Admin > Service Vendors
:::

... and click **Add vendor**:

![List of service vendors](/img/figures/first-steps/first-steps-step3-service-vendor-overview.png)

Enter a name, a description and a logo (optional) for your service vendor and click **Create**:

![Form for a new service vendor](/img/figures/first-steps/first-steps-step3-new-service-vendor-form.png)

Add the user `fabos` as developer to your service vendor to be able to create and manage service offerings for it. To do
so, open the actions menu (three dots) of the vendor and select **Developers**:

![Actions menu of a service vendor](/img/figures/first-steps/first-steps-step3-select-new-service-vendor.png)

Select the user `fabos` in the field **Add developers**. The user is added at once:

![Developers of a service vendor](/img/figures/first-steps/first-steps-step3-select-fabos-user-as-developer.png)

## Create Service Offering Category

:::info GO TO
Admin > Service Categories
:::

... and click **Add category** if you do not have a service category yet or want to add another one:

![List of service categories](/img/figures/first-steps/first-steps-step3-service-category-overview.png)

Enter a name for your service category and click **Create**:

![Form for a new service category](/img/figures/first-steps/first-steps-step3-service-category-form.png)
