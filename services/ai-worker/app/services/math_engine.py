from __future__ import annotations

import math
import re
from typing import Any
import pint
import sympy as sp
from pydantic import BaseModel, Field

_UREG = pint.UnitRegistry()
_Q = _UREG.Quantity


class MathLineRequest(BaseModel):
    lines: list[str] = Field(min_length=1)
    plot_x_min: float = -10.0
    plot_x_max: float = 10.0
    plot_samples: int = Field(default=81, ge=11, le=501)
    parameter_overrides: dict[str, float] = Field(default_factory=dict)


_UNIT_TOKEN_RE = re.compile(
    r"(?P<num>\d+(?:\.\d+)?)\s*(?P<unit>[a-zA-Z]+(?:\s*/\s*[a-zA-Z]+(?:\^\d+)?)?)"
)
_FUNC_DEF_RE = re.compile(r"^(?:y|f\s*\(\s*x\s*\))\s*=\s*(.+)$", re.IGNORECASE)
_ASSIGN_RE = re.compile(r"^(?P<var>[a-zA-Z_]\w*)\s*=\s*(?P<rhs>.+)$")


def _normalize_expr(raw: str) -> str:
    s = raw.strip().replace("^", "**")
    # Insert implicit multiplication between number and variable/paren: 2x -> 2*x, 2(x+1) -> 2*(x+1)
    s = re.sub(r"(\d)\s*([a-zA-Z(])", r"\1*\2", s)
    return s


def _try_parse_pint_quantity(expr: str, unit_scope: dict[str, Any]) -> pint.Quantity | None:
    """
    Evaluates expressions with physical units (e.g. '2.5 kg', '9.81 m/s^2',
    '120 mm + 4.5 inch', or 'm * a' using variables from unit_scope).
    User-defined variables in unit_scope always take precedence over unit aliases
    like 'm' (meter) or 'a' (annum) when evaluating variable formulas.
    """
    cleaned = expr.strip()
    if not cleaned:
        return None

    # 1. Prefer user-defined persistent variables from unit_scope when referenced
    if unit_scope:
        identifiers = set(re.findall(r"\b[a-zA-Z_]\w*\b", cleaned))
        if identifiers and identifiers.issubset(unit_scope.keys()):
            try:
                safe_env: dict[str, Any] = {k: v for k, v in unit_scope.items()}
                val = eval(_normalize_expr(cleaned), {"__builtins__": {}}, safe_env)  # noqa: S307
                if isinstance(val, pint.Quantity):
                    return val.to_base_units() if val.dimensionless else val.to_compact()
            except Exception:
                pass

    # 2. Direct Pint expression with mixed unit literals (e.g. "120 mm + 4.5 inch")
    try:
        if any(op in cleaned for op in ["+", "-"]) and not re.search(r"[*/()]", cleaned):
            terms = re.findall(r"[+-]?[^+-]+", cleaned)
            if len(terms) >= 2:
                accum: pint.Quantity | None = None
                target_unit = None
                for term in terms:
                    t = term.strip()
                    sign = -1.0 if t.startswith("-") else 1.0
                    body = t.lstrip("+-").strip()
                    q = _UREG.parse_expression(body)
                    if not isinstance(q, pint.Quantity):
                        return None
                    if accum is None:
                        target_unit = q.units
                        accum = sign * q
                    else:
                        accum = accum + (sign * q).to(target_unit)
                if accum is not None:
                    return accum.to(target_unit)
    except Exception:
        pass

    # 3. Direct single quantity literal like "2.5 kg" or "9.81 m/s^2"
    try:
        parsed = _UREG.parse_expression(cleaned)
        if isinstance(parsed, pint.Quantity):
            return parsed
    except Exception:
        pass

    return None


def _evaluate_2d_plot(
    rhs: str,
    numeric_scope: dict[str, float],
    x_min: float,
    x_max: float,
    samples: int,
) -> dict[str, Any] | None:
    try:
        x_sym = sp.Symbol("x")
        expr = sp.sympify(_normalize_expr(rhs))
        free_syms = sorted([str(s) for s in expr.free_symbols if str(s) != "x"])
        subs_map = {sp.Symbol(k): numeric_scope.get(k, 1.0) for k in free_syms}
        concrete = expr.subs(subs_map)
        fn = sp.lambdify(x_sym, concrete, modules=["math"])

        step = (x_max - x_min) / max(1, samples - 1)
        points: list[dict[str, float]] = []
        for i in range(samples):
            xv = x_min + i * step
            try:
                yv = float(fn(xv))
                if math.isfinite(yv):
                    points.append({"x": round(xv, 4), "y": round(yv, 4)})
            except Exception:
                continue

        return {
            "expression": rhs.strip(),
            "latex": sp.latex(expr),
            "parameters": [
                {"name": name, "value": numeric_scope.get(name, 1.0), "min": -10.0, "max": 10.0}
                for name in free_syms
            ],
            "points": points,
        }
    except Exception:
        return None


def evaluate_math_notes(req: MathLineRequest) -> dict[str, Any]:
    """
    Evaluates a sequence of Math Notes lines with:
    - Persistent variables across the page/region
    - Automatic mixed-unit conversion (Pint)
    - Live recalculation when upstream variables change
    - Interactive 2D Plot detection & point sampling (SymPy)
    """
    unit_scope: dict[str, pint.Quantity] = {}
    numeric_scope: dict[str, float] = dict(req.parameter_overrides)
    results: list[dict[str, Any]] = []

    for raw_line in req.lines:
        line = raw_line.strip()
        if not line:
            continue

        # Case 1: Function definition for 2D Interactive Plot (e.g. "y = 2x^2 - 3")
        fn_match = _FUNC_DEF_RE.match(line.rstrip("=").strip())
        if fn_match and "x" in fn_match.group(1):
            plot_data = _evaluate_2d_plot(
                fn_match.group(1),
                numeric_scope,
                req.plot_x_min,
                req.plot_x_max,
                req.plot_samples,
            )
            if plot_data:
                results.append(
                    {
                        "input": line,
                        "kind": "plot_2d",
                        "plot": plot_data,
                        "display_result": f"Plot({plot_data['expression']})",
                    }
                )
                continue

        # Case 2: Evaluation line ending with '=' (e.g. "F = m * a =" or "120 mm + 4.5 inch =")
        if line.endswith("="):
            body = line[:-1].strip()
            target_var: str | None = None
            assign_match = _ASSIGN_RE.match(body)
            if assign_match:
                target_var = assign_match.group("var")
                expr_str = assign_match.group("rhs").strip()
            else:
                expr_str = body

            qty = _try_parse_pint_quantity(expr_str, unit_scope)
            if qty is not None:
                # Simplify force units (kg * m / s^2 -> N) cleanly if applicable
                if qty.check("[force]"):
                    qty = qty.to("newton")
                val_rounded = round(float(qty.magnitude), 4)
                unit_str = f"{qty.units:~P}"
                if target_var:
                    unit_scope[target_var] = qty
                    numeric_scope[target_var] = val_rounded
                results.append(
                    {
                        "input": line,
                        "kind": "quantity_evaluation",
                        "variable": target_var,
                        "numeric_value": val_rounded,
                        "unit": unit_str,
                        "display_result": f"{val_rounded:g} {unit_str}".strip(),
                    }
                )
                continue

            # Symbolic / numeric SymPy evaluation
            try:
                sym_expr = sp.sympify(_normalize_expr(expr_str))
                subs = {sp.Symbol(k): v for k, v in numeric_scope.items()}
                evaluated = sym_expr.subs(subs)
                simplified = sp.simplify(evaluated)
                num_val = float(simplified.evalf()) if simplified.is_number else None
                if target_var and num_val is not None:
                    numeric_scope[target_var] = num_val
                display = (
                    f"{round(num_val, 6):g}" if num_val is not None else str(simplified)
                )
                results.append(
                    {
                        "input": line,
                        "kind": "symbolic_evaluation",
                        "variable": target_var,
                        "numeric_value": num_val,
                        "latex": sp.latex(simplified),
                        "display_result": display,
                    }
                )
            except Exception as exc:
                results.append({"input": line, "kind": "error", "error": str(exc)})
            continue

        # Case 3: Persistent variable assignment without trailing '=' (e.g. "m = 2.5 kg")
        assign_match = _ASSIGN_RE.match(line)
        if assign_match:
            var_name = assign_match.group("var")
            rhs = assign_match.group("rhs").strip()
            qty = _try_parse_pint_quantity(rhs, unit_scope)
            if qty is not None:
                unit_scope[var_name] = qty
                numeric_scope[var_name] = float(qty.magnitude)
                results.append(
                    {
                        "input": line,
                        "kind": "variable_assignment",
                        "variable": var_name,
                        "numeric_value": round(float(qty.magnitude), 4),
                        "unit": f"{qty.units:~P}",
                    }
                )
                continue

            try:
                sym_expr = sp.sympify(_normalize_expr(rhs)).subs(
                    {sp.Symbol(k): v for k, v in numeric_scope.items()}
                )
                num_val = float(sym_expr.evalf())
                numeric_scope[var_name] = num_val
                results.append(
                    {
                        "input": line,
                        "kind": "variable_assignment",
                        "variable": var_name,
                        "numeric_value": num_val,
                    }
                )
            except Exception as exc:
                results.append({"input": line, "kind": "error", "error": str(exc)})
            continue

        results.append({"input": line, "kind": "unrecognized"})

    return {
        "results": results,
        "variables": {k: round(v, 6) for k, v in numeric_scope.items()},
    }
