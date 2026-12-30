import { createEffect } from "solid-js";
import type { JSX } from "@solidjs/web";
import { t } from "@stores";

type Selector = {
  label: TranslationKeys;
  id: string;
  onChange: (e: { target: HTMLSelectElement }) => void;
  value: string;
  hidden?: boolean;
  children: JSX.Element;
};

export function Selector(props: Selector) {
  let target!: HTMLSelectElement;
  // Apply the value after dynamic options are mounted.
  createEffect(
    () => props.value,
    (val) => {
      if (target && target.value !== val) target.value = val;
    },
  );
  return (
    <label class="setting-row picker" hidden={props.hidden} for={props.id}>
      <span>{t(props.label)}</span>
      <select id={props.id} onChange={(e) => props.onChange(e)} ref={target}>
        {props.children}
      </select>
      <i aria-hidden="true" class="ri-arrow-right-s-line" />
    </label>
  );
}
