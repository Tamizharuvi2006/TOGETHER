# Deploy Pookie Club on Vercel

Import `Tamizharuvi2006/TOGETHER` and use these project settings:

- Root Directory: repository root (leave blank or use `.`)
- Framework Preset: Other
- Install Command: blank
- Build Command: blank
- Output Directory: `website`

The root `vercel.json` sets the framework, commands, and output directory. No npm dependencies or Android build are needed. If this project previously used a different Root Directory, change it back to the repository root so Vercel can read this configuration, then redeploy the latest commit.

`website/` contains only the deployable HTML, CSS, and JavaScript. Android code, local configuration, and development files are not part of the website output. The APK download button points to the latest TOGETHER GitHub release.

The editable ChatGPT Sites checkout is `pookie-website/dist/`. After future website edits there, copy its three static files into `website/` before pushing to GitHub. Keep these copies in sync; Vercel deploys `website/`.
