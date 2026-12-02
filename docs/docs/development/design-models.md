# Design Models

This page collects design models of SLM. Click an image to enlarge it.

## Data model

![SLM data model](/img/model/slm-data-model.svg)

## User management and permissions

![User management overview](/img/model/User-Management_Overview.svg)

## Credential management

### Data model

![Credential management data model](/img/model/Credential-Management_Data-model.svg)

### Sequence: add credential

![Sequence: add credential](/img/model/Credential-Management_Sequence_Add-credential.svg)

## Capabilities

### State machine of a capability installation

States: `CREATED`, `INSTALLING`, `INSTALLED`, `UNINSTALLING`, `UNINSTALLED`, `FAILED`.

![Capability state machine](/img/model/Capability_State-Machine.svg)

## Firmware update

### State machine of a firmware update job

States: `CREATED`, `PREPARING`, `PREPARED`, `ACTIVATING`, `ACTIVATED`, `CANCELING`, `CANCELED`, `FAILED`.

![Firmware update state machine](/img/model/Firmware-Update_State-Machine.svg)
