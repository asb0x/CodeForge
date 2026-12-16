(comment) @comment
(string_literal) @string
(char_literal) @string
(number_literal) @number
(primitive_type) @type
(type_identifier) @type
(call_expression function: (identifier) @function.call)
(function_declarator declarator: (identifier) @function)
(preproc_include) @keyword
(preproc_def) @keyword
[
  "if" "else" "for" "while" "do" "switch" "case" "default"
  "break" "continue" "return" "goto" "sizeof" "typedef"
  "struct" "union" "enum" "static" "extern" "const" "volatile"
] @keyword
