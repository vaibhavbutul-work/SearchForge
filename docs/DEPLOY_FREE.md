# Free demo and hosting

Everything SearchForge needs is free and open: Java, PostgreSQL or H2, ONNX models from Hugging Face, and optionally Ollama for local AI answers. No paid API is used by default.

## 1. One command on your machine

```bash
./scripts/demo.sh          # macOS / Linux / Git Bash
.\scripts\demo.ps1         # Windows PowerShell
```

- **With Docker:** builds one container holding the web UI, the API, 50 seeded pages and the two ONNX models (~180 MB, downloaded during the build). Open http://localhost:8080. The admin console at `/admin` uses the local demo key `sf-dev-admin-key-2026` (set `DEMO_ADMIN_API_KEY` to change it). The port is only reachable from your own machine.
- **Without Docker:** starts the backend (`dev` profile, in-memory H2, seeded data) and the Vite dev server. Open http://localhost:5173.
- **Free AI answers:** add `--ai` / `-AI`. This also starts Ollama and pulls `llama3.2:3b` (about 2 GB, once). Without it, answers are extractive quotes from the top results, which is also free.

The demo uses the `dev,demo` profiles. Data is in memory, so it resets on restart. For a persistent setup use `docker-compose.prod.yml` with PostgreSQL.

## 2. Free public demo on Hugging Face Spaces

Docker Spaces on the free CPU tier have enough memory for the JVM and both ONNX models. A Space sleeps when idle and wakes on the next visit, which takes about a minute.

1. Create a free account at huggingface.co, then **New Space**. Choose SDK **Docker** with a blank template and the free CPU hardware.
2. Push this project into the Space with `Dockerfile.demo` as its `Dockerfile`:

   ```bash
   git clone https://huggingface.co/spaces/<your-user>/searchforge hf-space
   git archive HEAD | tar -x -C hf-space
   cd hf-space
   mv Dockerfile.demo Dockerfile
   ```

3. Put this header at the very top of the Space's `README.md`. It tells Hugging Face which port the app listens on:

   ```yaml
   ---
   title: SearchForge
   sdk: docker
   app_port: 8080
   ---
   ```

4. `git add . && git commit -m "Deploy SearchForge" && git push`. The first build takes several minutes.
5. Optional: to use `/admin` on the public demo, add a Space **secret** named `SEARCHFORGE_ADMIN_API_KEY` with a long random value. Without it, crawling and index rebuilds stay locked, which is the right default for a public link.

## 3. Other free options

- **GitHub Pages** already hosts the documentation site (`docs-site`, see `.github/workflows/pages.yml`). It serves static files only and cannot run the backend.
- **Any free Docker host** can run `Dockerfile.demo`. The `demo` profile reads the port from `PORT` when the host provides one. Plan for 2 GB of memory: with 1 GB the app starts, but the JVM plus the two ONNX models fill about 95% of it under light load.
