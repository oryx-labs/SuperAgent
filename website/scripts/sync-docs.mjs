// Copies the engineering design docs (docs/*.html) into the site's static folder, so the website
// serves them at /tech/ without keeping a second copy in the repository. Run by docs:dev and
// docs:build; public/tech is generated and ignored by git.
import { cpSync, existsSync, mkdirSync, readdirSync, rmSync, copyFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const here = dirname(fileURLToPath(import.meta.url))
const site = resolve(here, '..')
const source = resolve(site, '..', 'docs')
const target = resolve(site, 'public', 'tech')

if (!existsSync(source)) {
  console.warn(`[sync-docs] ${source} not found; leaving public/tech untouched`)
  process.exit(0)
}

rmSync(target, { recursive: true, force: true })
mkdirSync(target, { recursive: true })

// A deleted doc must not survive in a previous build's output.
rmSync(resolve(site, '.vitepress', 'dist'), { recursive: true, force: true })

function copyHtml(from, to) {
  let count = 0
  for (const name of readdirSync(from)) {
    if (name.endsWith('.html')) {
      copyFileSync(join(from, name), join(to, name))
      count++
    }
  }
  return count
}

let pages = copyHtml(source, target)

// The shared sidebar script every page loads; without it /tech/ pages have no navigation.
const nav = join(source, 'nav.js')
if (existsSync(nav)) copyFileSync(nav, join(target, 'nav.js'))

// prd/ holds the older product and architecture pieces; they link to each other and to images.
const prd = join(source, 'prd')
if (existsSync(prd)) {
  const out = join(target, 'prd')
  mkdirSync(out, { recursive: true })
  pages += copyHtml(prd, out)
  const prdImages = join(prd, 'images')
  if (existsSync(prdImages)) cpSync(prdImages, join(out, 'images'), { recursive: true })
}

// The plugin doc embeds two figures from docs/images.
const images = join(source, 'images')
if (existsSync(images)) cpSync(images, join(target, 'images'), { recursive: true })

console.log(`[sync-docs] ${pages} pages → public/tech`)
