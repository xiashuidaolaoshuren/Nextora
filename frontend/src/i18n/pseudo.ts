import { parse, TYPE } from '@formatjs/icu-messageformat-parser'
import type { MessageFormatElement } from '@formatjs/icu-messageformat-parser'
import type { Catalog } from './messages'

const ACCENTS: Record<string, string> = {
  a: 'á',
  e: 'é',
  i: 'í',
  o: 'ó',
  u: 'ú',
  A: 'Á',
  E: 'É',
  I: 'Í',
  O: 'Ó',
  U: 'Ú',
}

function accent(text: string): string {
  return text.replace(/[aeiouAEIOU]/g, (letter) => ACCENTS[letter] ?? letter)
}

function lengthen(text: string): string {
  return `[${accent(text)}${'·'.repeat(Math.max(1, Math.ceil(text.length * 0.4)))}]`
}

function styleSuffix(style: unknown): string {
  return typeof style === 'string' || typeof style === 'number' ? `, ${style}` : ''
}

function printOptions(options: Record<string, { value: MessageFormatElement[] }>): string {
  return Object.entries(options)
    .map(([key, option]) => `${key} {${print(option.value)}}`)
    .join(' ')
}

function print(nodes: MessageFormatElement[]): string {
  return nodes
    .map((node) => {
      switch (node.type) {
        case TYPE.literal:
          return node.value
        case TYPE.argument:
          return `{${node.value}}`
        case TYPE.number:
          return `{${node.value}, number${styleSuffix(node.style)}}`
        case TYPE.date:
          return `{${node.value}, date${styleSuffix(node.style)}}`
        case TYPE.time:
          return `{${node.value}, time${styleSuffix(node.style)}}`
        case TYPE.select:
          return `{${node.value}, select, ${printOptions(node.options)}}`
        case TYPE.plural:
          return `{${node.value}, plural,${node.offset ? ` offset:${node.offset}` : ''} ${printOptions(node.options)}}`
        case TYPE.pound:
          return '#'
        case TYPE.tag:
          return `<${node.value}>${print(node.children)}</${node.value}>`
      }
    })
    .join('')
}

function transform(nodes: MessageFormatElement[]): MessageFormatElement[] {
  return nodes.map((node) => {
    switch (node.type) {
      case TYPE.literal:
        return { ...node, value: lengthen(node.value) }
      case TYPE.select:
      case TYPE.plural:
        return {
          ...node,
          options: Object.fromEntries(
            Object.entries(node.options).map(([key, option]) => [
              key,
              { ...option, value: transform(option.value) },
            ]),
          ),
        }
      case TYPE.tag:
        return { ...node, children: transform(node.children) }
      default:
        return node
    }
  })
}

export function pseudoLocalize(catalog: Catalog): Catalog {
  return Object.fromEntries(
    Object.entries(catalog).map(([id, message]) => [id, print(transform(parse(message)))]),
  )
}
