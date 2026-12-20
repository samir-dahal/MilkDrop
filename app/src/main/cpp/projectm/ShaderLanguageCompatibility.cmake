# Brace initializers store their elements in a linked expression list.
# Visit every element so pruning retains functions called after the first one.
patch_projectm_copy(hlslparser vendor/hlslparser/src/HLSLTree.cpp
    [=[    /*do {
        VisitExpression(node->assignment);
        node = node->nextDeclaration;
    } while (node);*/
    if (node->assignment != NULL) {
        VisitExpression(node->assignment);
    }]=]
    [=[    for (auto* element = node->assignment; element; element = element->nextExpression)
    {
        VisitExpression(element);
    }]=]
)

# HLSL applies scalar addition and subtraction to every matrix element.
# GLSL has the same operators, but casting that scalar to matN fills only the diagonal.
patch_projectm_copy(hlslparser vendor/hlslparser/src/GLSLGenerator.cpp
    [=[            if ((m_version == Version_110 || m_version == Version_120 || m_version == Version_100_ES) && binaryExpression->binaryOp == HLSLBinaryOp_Mod) {]=]
    [=[            if (IsMatrixType(binaryExpression->expressionType.baseType))
            {
                if (binaryExpression->binaryOp == HLSLBinaryOp_Add ||
                    binaryExpression->binaryOp == HLSLBinaryOp_Sub)
                {
                    if (IsScalarType(binaryExpression->expression1->expressionType)) dstType1 = &kFloatType;
                    if (IsScalarType(binaryExpression->expression2->expressionType)) dstType2 = &kFloatType;
                }
                else if ((binaryExpression->binaryOp == HLSLBinaryOp_AddAssign ||
                          binaryExpression->binaryOp == HLSLBinaryOp_SubAssign) &&
                         IsScalarType(binaryExpression->expression2->expressionType))
                {
                    dstType2 = &kFloatType;
                }
            }
            if ((m_version == Version_110 || m_version == Version_120 || m_version == Version_100_ES) && binaryExpression->binaryOp == HLSLBinaryOp_Mod) {]=]
)

include(${CMAKE_CURRENT_LIST_DIR}/ShaderRemainderAssignment.cmake)

# Disabled effects in legacy presets can divide a zero strength by a zero
# distance. Keep that contribution zero instead of poisoning the whole frame.
# The legacy Direct3D compiler cancels repeated uniform components in ratios
# and products. Preserve zero-strength division elsewhere.
patch_projectm_copy(hlslparser vendor/hlslparser/src/GLSLGenerator.cpp
    [=[#include <string>]=] [=[#include <string>
#include <cmath>]=]
    [=[void GLSLGenerator::OutputExpression(HLSLExpression* expression, const HLSLType* dstType)]=]
    [=[static bool ReadSignedNumericLiteral(const HLSLExpression* expression, float& value)
{
    float sign = 1.0f;
    if (expression->nodeType == HLSLNodeType_UnaryExpression)
    {
        const auto* unary = static_cast<const HLSLUnaryExpression*>(expression);
        if (unary->unaryOp != HLSLUnaryOp_Positive && unary->unaryOp != HLSLUnaryOp_Negative)
            return false;
        sign = unary->unaryOp == HLSLUnaryOp_Negative ? -1.0f : 1.0f;
        expression = unary->expression;
    }
    if (expression->nodeType != HLSLNodeType_LiteralExpression)
        return false;
    const auto* literal = static_cast<const HLSLLiteralExpression*>(expression);
    if (literal->type == HLSLBaseType_Float)
        value = sign * literal->fValue;
    else if (literal->type == HLSLBaseType_Int)
        value = sign * static_cast<float>(literal->iValue);
    else
        return false;
    return true;
}

// D3DX9's legacy compiler uses zero as the reciprocal of a literal zero.
// Limit this rule to literal operands, which do not need to be evaluated at runtime.
static int LiteralZeroDivisorReciprocals(const HLSLExpression* divisor, int width, float (&values)[4])
{
    int count = 0;
    if (divisor->nodeType == HLSLNodeType_ConstructorExpression)
    {
        const auto* constructor = static_cast<const HLSLConstructorExpression*>(divisor);
        if (constructor->expressionType.baseType != HLSLBaseType_Float + width - 1)
            return 0;
        for (auto* arg = constructor->argument; arg; arg = arg->nextExpression)
        {
            if (count == width || !ReadSignedNumericLiteral(arg, values[count]))
                return 0;
            ++count;
        }
    }
    else if (ReadSignedNumericLiteral(divisor, values[0]))
    {
        count = 1;
    }

    if (count != 1 && count != width)
        return 0;

    bool hasZero = false;
    for (int i = 0; i < count; ++i)
    {
        hasZero |= values[i] == 0.0f;
        values[i] = values[i] == 0.0f ? 0.0f : 1.0f / values[i];
        if (!std::isfinite(values[i]))
            return 0;
    }
    return hasZero ? count : 0;
}

static bool IsSameUniformComponent(HLSLTree& tree, const HLSLExpression* lhs,
                                   const HLSLExpression* rhs)
{
    if (lhs->nodeType != HLSLNodeType_MemberAccess || rhs->nodeType != HLSLNodeType_MemberAccess)
        return false;

    const auto* left = static_cast<const HLSLMemberAccess*>(lhs);
    const auto* right = static_cast<const HLSLMemberAccess*>(rhs);
    if (!left->swizzle || !right->swizzle || strcmp(left->field, right->field) != 0 ||
        left->object->nodeType != HLSLNodeType_IdentifierExpression ||
        right->object->nodeType != HLSLNodeType_IdentifierExpression)
        return false;

    const auto* leftObject = static_cast<const HLSLIdentifierExpression*>(left->object);
    const auto* rightObject = static_cast<const HLSLIdentifierExpression*>(right->object);
    if (!leftObject->global || !rightObject->global || strcmp(leftObject->name, rightObject->name) != 0)
        return false;

    const auto* declaration = tree.FindGlobalDeclaration(leftObject->name);
    return declaration && (declaration->type.flags & HLSLTypeFlag_Uniform);
}

void GLSLGenerator::OutputExpression(HLSLExpression* expression, const HLSLType* dstType)]=]
    [=[            if ((m_version == Version_110 || m_version == Version_120 || m_version == Version_100_ES) && binaryExpression->binaryOp == HLSLBinaryOp_Mod) {]=]
    [=[            // GLSL supports matrix/scalar division directly. Promoting the
            // divisor to a matrix would introduce zeros off its diagonal.
            if ((binaryExpression->binaryOp == HLSLBinaryOp_Div ||
                 binaryExpression->binaryOp == HLSLBinaryOp_DivAssign) &&
                IsMatrixType(binaryExpression->expression1->expressionType.baseType) &&
                IsScalarType(binaryExpression->expression2->expressionType))
            {
                dstType2 = &kFloatType;
            }

            const auto resultType = binaryExpression->expressionType.baseType;
            const auto divide = binaryExpression->binaryOp == HLSLBinaryOp_Div;
            const auto divideAssign = binaryExpression->binaryOp == HLSLBinaryOp_DivAssign;
            float reciprocals[4];
            const int reciprocalCount = (divide || divideAssign) &&
                resultType >= HLSLBaseType_Float && resultType <= HLSLBaseType_Float4
                ? LiteralZeroDivisorReciprocals(binaryExpression->expression2,
                                               resultType - HLSLBaseType_Float + 1, reciprocals)
                : 0;
            if (reciprocalCount > 0) {
                m_writer.Write("(");
                OutputExpression(binaryExpression->expression1, divideAssign ? nullptr : dstType1);
                m_writer.Write(divideAssign ? " *= " : " * ");
                if (reciprocalCount > 1)
                    m_writer.Write("vec%d(", reciprocalCount);
                for (int i = 0; i < reciprocalCount; ++i) {
                    char buffer[64];
                    String_FormatFloat(buffer, sizeof(buffer), reciprocals[i]);
                    m_writer.Write("%s%s", i == 0 ? "" : ", ", buffer);
                }
                m_writer.Write(reciprocalCount > 1 ? "))" : ")");
            } else if (binaryExpression->binaryOp == HLSLBinaryOp_Div &&
                binaryExpression->expressionType.baseType >= HLSLBaseType_Float &&
                binaryExpression->expressionType.baseType <= HLSLBaseType_Float4) {
                const auto type = binaryExpression->expressionType.baseType;
                auto* numerator = binaryExpression->expression1;
                auto* divisor = binaryExpression->expression2;
                HLSLExpression* remainingFactor = nullptr;
                if (type == HLSLBaseType_Float && numerator->nodeType == HLSLNodeType_BinaryExpression)
                {
                    auto* product = static_cast<HLSLBinaryExpression*>(numerator);
                    if (product->binaryOp == HLSLBinaryOp_Mul)
                    {
                        if (IsSameUniformComponent(*m_tree, product->expression2, divisor))
                            remainingFactor = product->expression1;
                        else if (IsSameUniformComponent(*m_tree, product->expression1, divisor))
                            remainingFactor = product->expression2;
                    }
                }

                if (remainingFactor)
                {
                    OutputExpression(remainingFactor, &binaryExpression->expressionType);
                }
                else if (type == HLSLBaseType_Float && IsSameUniformComponent(*m_tree, numerator, divisor))
                {
                    m_writer.Write("1.0");
                }
                else
                {
                    m_writer.Write("milkdrop_divide(");
                    OutputExpression(binaryExpression->expression1, &binaryExpression->expressionType);
                    m_writer.Write(", ");
                    OutputExpression(binaryExpression->expression2, &binaryExpression->expressionType);
                    m_writer.Write(")");
                }
            } else if ((m_version == Version_110 || m_version == Version_120 || m_version == Version_100_ES) && binaryExpression->binaryOp == HLSLBinaryOp_Mod) {]=]
    [=[    // Output the special function used to access rows in a matrix.]=]
    [=[    // Equal finite inputs must yield an exact one before frac() can wrap
    // a rounded quotient across an integer boundary.
    m_writer.WriteLine(0, "float milkdrop_divide(float x, float y) {");
    m_writer.WriteLine(1, "if (x == y && !isinf(x)) return x == 0.0 ? 0.0 : 1.0;");
    m_writer.WriteLine(1, "return x / y;");
    m_writer.WriteLine(0, "}");
    for (int n = 2; n <= 4; ++n) {
        const std::string type = "vec" + std::to_string(n);
        std::string body = type + " milkdrop_divide(" + type + " x, " + type + " y) { return " + type + "(";
        for (int i = 0; i < n; ++i) {
            if (i) body += ",";
            const std::string channel(1, "xyzw"[i]);
            body += "milkdrop_divide(x." + channel + ",y." + channel + ")";
        }
        body += "); }";
        m_writer.WriteLine(0, "%s", body.c_str());
    }
    // Output the special function used to access rows in a matrix.]=]
)

# Parenthesized constructors are expressions, not C-style casts. Parse them via
# the regular expression path so postfix swizzles and indexing bind after ')'.
patch_projectm_copy(hlslparser vendor/hlslparser/src/HLSLParser.cpp
    [=[        HLSLType type;
        bool parsedConstructor = false;
        if (AcceptType(false, type))
        {
            // This is actually a type constructor like (float2(...
            if (Accept('('))
            {
                needsExpressionEndChar = expressionEndChar;
                if (!ParsePartialConstructor(expression, type.baseType, type.typeName))
                {
                    return false;
                }
                // Continue below to also parse postfix operators, e.g. the swizzle in (float3(a, b, c).xyy * d)
                parsedConstructor = true;]=]
    [=[        const char* expressionStart = m_tokenizer.getLastPos(false);
        HLSLType type;
        if (AcceptType(false, type))
        {
            if (Accept('('))
            {
                m_tokenizer.ReturnToPos(expressionStart);
                m_tokenizer.Next();]=]
    [=[!parsedConstructor && !ParseExpressionList(expressionEndChar, false, expression, numArguments)]=]
    [=[!ParseExpressionList(expressionEndChar, false, expression, numArguments)]=]
    [=[!parsedConstructor && expressionEndChar == ')']=]
    [=[expressionEndChar == ')']=]
)

# Function-like macros substitute tokens, including multiple statements. Do not
# invent parentheses around their bodies; authors supply grouping when needed.
patch_projectm_copy(hlslparser vendor/hlslparser/src/HLSLParser.cpp
    [=[    // Surround macro definition with parenthesis
    sourcePreprocessed.append("(");]=]
    [=[    // Preserve the function-like macro's original grouping.
    sourcePreprocessed.append(" ");]=]
    [=[    // Surround macro definition with parenthesis
    sourcePreprocessed.append(")");]=]
    [=[    // Separate the expansion from the following token.
    sourcePreprocessed.append(" ");]=]
)

# HLSL permits whitespace between '#' and a directive's name.
patch_projectm_copy(hlslparser vendor/hlslparser/src/HLSLParser.cpp
    [=[    // Prepare next token
    m_tokenizer.Next();]=]
    [=[    // Empty object-like defines end here; do not consume the next line.
    m_tokenizer.Next(false);]=]
)
patch_projectm_copy(hlslparser vendor/hlslparser/src/GLSLGenerator.cpp
    [=[        name = "mod";]=]
    [=[        name = "milkdrop_signed_remainder";]=]
    [=[            m_writer.Write("mod(");]=]
    [=[            m_writer.Write("milkdrop_signed_remainder(");]=]
    [=[    // Output the special function used to access rows in a matrix.]=]
    [=[    // HLSL remainder truncates toward zero; GLSL mod uses floor. Keep
    // operands as function parameters so side effects are evaluated only once.
    for (int n = 1; n <= 4; ++n)
    {
        const std::string type = n == 1 ? "float" : "vec" + std::to_string(n);
        m_writer.WriteLine(0, "%s milkdrop_signed_remainder(%s x, %s y) { return x - y * trunc(x / y); }", type.c_str(), type.c_str(), type.c_str());
        if (n > 1)
        {
            m_writer.WriteLine(0, "%s milkdrop_signed_remainder(%s x, float y) { return x - y * trunc(x / y); }", type.c_str(), type.c_str());
            m_writer.WriteLine(0, "%s milkdrop_signed_remainder(float x, %s y) { return x - y * trunc(x / y); }", type.c_str(), type.c_str());
        }
    }
    // Output the special function used to access rows in a matrix.]=]
)
patch_projectm_copy(hlslparser vendor/hlslparser/src/HLSLTokenizer.cpp
    [=[    // Must be an identifier or a reserved word.]=]
    [=[    if (m_buffer[0] == '#')
    {
        const char* word = m_buffer + 1;
        while (word < m_bufferEnd && (*word == ' ' || *word == '\t')) ++word;
        const char* directives[] = {"define", "if", "else", "endif"};
        const int tokens[] = {HLSLToken_PreprocessorDefine, HLSLToken_PreprocessorIf,
                              HLSLToken_PreprocessorElse, HLSLToken_PreprocessorEndif};
        for (int i = 0; i < 4; ++i)
        {
            const size_t n = strlen(directives[i]);
            if (static_cast<size_t>(m_bufferEnd - word) >= n &&
                strncmp(word, directives[i], n) == 0 &&
                (word + n == m_bufferEnd || !isalnum(word[n]) && word[n] != '_'))
            {
                m_buffer = word + n;
                m_token = tokens[i];
                return;
            }
        }
    }
    // Must be an identifier or a reserved word.]=]
)
patch_projectm_copy(hlslparser vendor/hlslparser/src/HLSLParser.cpp
    [=[return Expect(')') && ParseExpression(castingExpression->expression);]=]
    [=[// A cast binds to its unary/postfix operand, not the following comparison.
            return Expect(')') && ParseBinaryExpression(100, castingExpression->expression);]=]
    [=[        if (m_tokenizer.GetToken() != ';' && !ParseDeclaration(forStatement->initialization) && !ParseExpression(forStatement->initializationWithoutType))
        {
            return false;
        }
        if (!Expect(';'))
        {
            return false;
        }]=]
    [=[        if (ParseDeclaration(forStatement->initialization))
        {
            if (!Expect(';')) return false;
        }
        else
        {
            int count = 0;
            if (!ParseExpressionList(';', true, forStatement->initializationWithoutType, count)) return false;
        }]=]
    [=[ParseExpressionList(')', false, forStatement->increment, incrementCount)]=]
    [=[ParseExpressionList(')', true, forStatement->increment, incrementCount)]=]
)
patch_projectm_copy(hlslparser vendor/hlslparser/src/GLSLGenerator.cpp
    [=[OutputExpression(forStatement->initializationWithoutType);]=]
    [=[OutputExpressionList(forStatement->initializationWithoutType);]=]
)
patch_projectm_copy(Renderer src/libprojectM/Renderer/TextureManager.cpp
    [=[    Preload();]=]
    [=[    m_extensions.emplace_back(".jfif");
    Preload();]=]
)

# HLSL flattens four float4 initializer values into a 16-element scalar array.
# Use a helper so every vector expression is evaluated exactly once.
patch_projectm_copy(hlslparser vendor/hlslparser/src/GLSLGenerator.cpp
    [=[    // Output the special function used to access rows in a matrix.]=]
    [=[    m_writer.WriteLine(0, "float[16] milkdrop_flatten_vec4_array(vec4 a, vec4 b, vec4 c, vec4 d) {");
    m_writer.WriteLine(1, "return float[16](a.x,a.y,a.z,a.w,b.x,b.y,b.z,b.w,c.x,c.y,c.z,c.w,d.x,d.y,d.z,d.w);");
    m_writer.WriteLine(0, "}");
    // Output the special function used to access rows in a matrix.]=]
    [=[       m_writer.Write( "%s[]( ", GetTypeName( declaration->type ) );]=]
    [=[       int elements = 0, vectorCount = 0;
       bool fourVectors = declaration->type.baseType == HLSLBaseType_Float &&
                          m_tree->GetExpressionValue(declaration->type.arraySize, elements) && elements == 16;
       for (auto* value = declaration->assignment; value; value = value->nextExpression)
       {
           ++vectorCount;
           fourVectors = fourVectors && value->expressionType.baseType == HLSLBaseType_Float4;
       }
       if (fourVectors && vectorCount == 4)
           m_writer.Write("milkdrop_flatten_vec4_array(");
       else
           m_writer.Write( "%s[]( ", GetTypeName( declaration->type ) );]=]
)
patch_projectm_copy(hlslparser vendor/hlslparser/src/HLSLTree.cpp
    [=[    if (node->initializationWithoutType) VisitExpression(node->initializationWithoutType);]=]
    [=[    for (auto* init = node->initializationWithoutType; init; init = init->nextExpression)
        VisitExpression(init);]=]
)

# Texture names are identifiers, not substrings of helper function names.
patch_projectm_copy(MilkdropPreset src/libprojectM/MilkdropPreset/MilkdropShader.cpp
    [=[#include <regex>]=] [=[#include <regex>
#include <cctype>]=]
    [=[        found += 8;
        size_t const end = stripped.find_first_of(" ;,\n\r)", found);]=]
    [=[        const size_t tokenStart = found;
        found += 8;
        if (tokenStart > 0 && (std::isalnum(static_cast<unsigned char>(stripped[tokenStart - 1])) || stripped[tokenStart - 1] == '_')) {
            found = stripped.find("sampler_", found);
            continue;
        }
        size_t const end = stripped.find_first_not_of("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_", found);]=]
    [=[            if (sampler != "state")]=]
    [=[            const size_t next = stripped.find_first_not_of(" \t\r\n", end);
            if (sampler != "state" && (next == std::string::npos || stripped[next] != '('))]=]
    [=[    while (found != std::string::npos)
    {
        found += 8;
        size_t const end = stripped.find_first_of(" ;,.\n\r)", found);

        if (end != std::string::npos)
        {
            std::string const sampler = stripped.substr(static_cast<int>(found), static_cast<int>(end - found));
            m_samplerNames.insert(sampler);
        }

        found = stripped.find("texsize_", found);
    }]=]
    [=[    while (found != std::string::npos)
    {
        const size_t tokenStart = found;
        found += 8;
        if (tokenStart > 0 && (std::isalnum(static_cast<unsigned char>(stripped[tokenStart - 1])) || stripped[tokenStart - 1] == '_'))
        {
            found = stripped.find("texsize_", found);
            continue;
        }

        // Operators can follow a texsize uniform without whitespace.
        const size_t end = stripped.find_first_not_of("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_", found);
        if (end != found)
        {
            m_samplerNames.insert(stripped.substr(found, end - found));
        }

        found = stripped.find("texsize_", found);
    }]=]
)

# Remove legacy sampler state assignments without shifting shader source offsets.
patch_projectm_copy(MilkdropPreset src/libprojectM/MilkdropPreset/MilkdropShader.cpp
    [=[    found = stripped.find("sampler_state");
    while (found != std::string::npos)
    {
        auto const samplerStatePos = found;

        // Now go backwards and find the assignment
        found = stripped.rfind('=', found);
        auto startPos = found;

        // Find closing brace and semicolon
        found = stripped.find('}', found);
        found = stripped.find(';', found);

        // Only remove the range if it actually contains this sampler_state, so unrelated code is never removed.
        if (startPos != std::string::npos && found != std::string::npos && found > samplerStatePos)
        {
            // Remove the block from the actual program, then re-strip so positions keep mapping 1:1.
            program.replace(startPos, found - startPos, "");
            stripped = Utils::StripComments(program);
        }
        else
        {
            // No closing brace and semicolon.
            break;
        }

        found = stripped.find("sampler_state");
    }]=]
    [=[    static const std::regex samplerStateInitializer(R"(=\s*sampler_state\s*\{[^}]*\}(?=\s*;))");
    for (std::sregex_iterator match(stripped.begin(), stripped.end(), samplerStateInitializer), end;
         match != end; ++match)
    {
        const auto start = static_cast<std::size_t>(match->position());
        const auto finish = start + static_cast<std::size_t>(match->length());
        for (auto pos = start; pos < finish; ++pos)
        {
            if (program[pos] != '\r' && program[pos] != '\n') program[pos] = ' ';
        }
    }]=]
)

# Retry legacy D3DX9 loop scope when the standard HLSL parse fails.
patch_projectm_copy(hlslparser vendor/hlslparser/src/HLSLParser.h
    [=[    HLSLParser(Allocator* allocator, HLSLTree *tree);]=]
    [=[    HLSLParser(Allocator* allocator, HLSLTree *tree);
    void UseLegacyForScope() { m_legacyForScope = true; }]=]
    [=[    Array<Variable>         m_variables;]=]
    [=[    bool m_legacyForScope{false};
    Array<Variable>         m_variables;]=]
)

patch_projectm_copy(hlslparser vendor/hlslparser/src/HLSLParser.cpp
    [=[        BeginScope();
        if (ParseDeclaration(forStatement->initialization))]=]
    [=[        // Legacy FXC keeps for-loop declarations in the enclosing scope.
        if (!m_legacyForScope) BeginScope();
        if (ParseDeclaration(forStatement->initialization))]=]
    [=[        if (!ParseStatementOrBlock(forStatement->statement, returnType))
        {
            return false;
        }
        EndScope();]=]
    [=[        if (!ParseStatementOrBlock(forStatement->statement, returnType))
        {
            return false;
        }
        if (!m_legacyForScope) EndScope();]=]
)

patch_projectm_copy(hlslparser vendor/hlslparser/src/GLSLGenerator.h
    [=[        Flag_AlternateNanPropagation = 1 << 4,]=]
    [=[        Flag_AlternateNanPropagation = 1 << 4,
        Flag_LegacyForScope = 1 << 5,]=]
)

patch_projectm_copy(hlslparser vendor/hlslparser/src/GLSLGenerator.cpp
    [=[            m_writer.BeginLine(indent, forStatement->fileName, forStatement->line);
            m_writer.Write("for (");
            if (forStatement->initialization != NULL)]=]
    [=[            const auto* declaration = forStatement->initialization;
            const bool hoist = declaration != NULL && (m_options.flags & Flag_LegacyForScope);
            if (hoist)
            {
                m_writer.BeginLine(indent, forStatement->fileName, forStatement->line);
                OutputDeclaration(forStatement->initialization, false);
                m_writer.EndLine(";");
            }
            m_writer.BeginLine(indent, forStatement->fileName, forStatement->line);
            m_writer.Write("for (");
            if (forStatement->initialization != NULL && !hoist)]=]
)

patch_projectm_copy(MilkdropPreset src/libprojectM/MilkdropPreset/MilkdropShader.cpp
    [=[    if (!parser.Parse("", sourcePreprocessed.c_str(), sourcePreprocessed.size()))]=]
    [=[    // Try the usual HLSL scope first, then support presets written for D3DX9.
    std::unique_ptr<M4::HLSLTree> legacyTree;
    auto* parsedTree = &tree;
    unsigned int flags = M4::GLSLGenerator::Flag_AlternateNanPropagation;
    bool parsed = parser.Parse("", sourcePreprocessed.c_str(), sourcePreprocessed.size());
    if (!parsed)
    {
        legacyTree = std::make_unique<M4::HLSLTree>(&allocator);
        M4::HLSLParser legacyParser(&allocator, legacyTree.get());
        legacyParser.UseLegacyForScope();
        parsed = legacyParser.Parse("", sourcePreprocessed.c_str(), sourcePreprocessed.size());
        parsedTree = legacyTree.get();
        flags |= M4::GLSLGenerator::Flag_LegacyForScope;
    }
    if (!parsed)]=]
    [=[generator.Generate(&tree, M4::GLSLGenerator::Target_FragmentShader,]=]
    [=[generator.Generate(parsedTree, M4::GLSLGenerator::Target_FragmentShader,]=]
    [=["PS", M4::GLSLGenerator::Options(M4::GLSLGenerator::Flag_AlternateNanPropagation)]=]
    [=["PS", M4::GLSLGenerator::Options(flags)]=]
)
