# Local patches for eclipse-slm/ansible-collection-slm

Local patches, not published. They replace AWX with the ansible-service in the external installer collection
https://github.com/eclipse-slm/ansible-collection-slm (base commit `342af4e`, branch `main`).

Apply in order with `git am`:

```bash
git clone https://github.com/eclipse-slm/ansible-collection-slm
cd ansible-collection-slm
git checkout 342af4e
git am /path/to/*.patch
```
