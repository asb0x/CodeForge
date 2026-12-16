(comment) @comment
(string_literal) @string
(number_literal) @number
(primitive_type) @type
(type_identifier) @type
(call_expression function: (identifier) @function.call)
(function_declarator declarator: (identifier) @function)
[
  "if" "else" "for" "while" "do" "switch" "case" "default"
  "break" "continue" "return" "class" "struct" "namespace"
  "using" "public" "private" "protected" "virtual" "override"
  "template" "typename" "auto" "constexpr" "new" "delete"
  "try" "catch" "throw" "const" "static"
] @keyword
