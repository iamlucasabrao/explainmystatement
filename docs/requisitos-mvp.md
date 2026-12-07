# Requisitos do MVP: explainmystatement (Predictive Financial Assistant)

Versão 0.1, 06/12/2026. Base: `docs/research/analise-mercado.md`. As premissas abaixo foram definidas e podem ser revistas. Metas numéricas marcadas como **[meta proposta]** são alvos de produto a calibrar no piloto, não dados de mercado.

## 1. Visão, persona e problema

### Visão e proposta de valor
"Antes de parcelar, veja como ficam suas próximas faturas e entenda o que você já paga."

O usuário envia o PDF da fatura. O app (a) decodifica cada lançamento, (b) aponta cobranças suspeitas ou escondidas com o valor em R$/mês, (c) projeta as próximas faturas pelas parcelas já assumidas e (d) simula uma nova compra parcelada. Sem conectar banco, sem guardar o arquivo.

### Premissas
- Mercado Brasil, web mobile-first, produto monetizável (freemium provável).
- Entrada por upload de PDF. Print/foto fica para depois. Sem Open Finance.
- Privacidade como argumento: processar e apagar o original, com retenção clara (LGPD).

### Persona principal: "Camila, a parceladora multi-cartão"
- Tem 2 ou mais cartões de crédito, parcela com frequência, usa o parcelamento para "caber no orçamento".
- Desconfia da fatura: não reconhece descritores, suspeita de assinaturas e tarifas, não sabe quanto já está comprometido nos próximos meses.
- Não quer conectar o banco por desconfiança, ou usa apps que não cobrem seus cartões.
- Persona secundária (não priorizada): quem quer só cancelar assinaturas esquecidas.

### Problema
1. Parcelas espalhadas em vários cartões escondem o comprometimento futuro da renda.
2. Faturas têm descritores obscuros e cobranças recorrentes ou tarifas que o usuário não identifica.
3. Os bancos explicam a fatura apenas dentro do próprio app (C6 e Itaú em 2026), nunca de forma cruzada entre emissores.

Sinais de demanda da pesquisa: 82% das famílias endividadas (CNC, jul/2026), 65% com mais de um cartão (Serasa/Opinion Box, sem amostra divulgada). São sinais de contexto, não validação do produto.

### Hipótese principal
Usuários multi-cartão enviam a fatura e acham a previsão de faturas futuras e/ou as cobranças encontradas úteis o bastante para voltar com a fatura seguinte.

## 2. Escopo

### Dentro do MVP
1. Upload de PDF de fatura (até 4 a 5 emissores a confirmar no piloto) e extração de lançamentos.
2. Suporte a múltiplas faturas/cartões na mesma conta, com histórico entre uploads.
3. Decodificação de descritores com explicação em linguagem simples.
4. Detecção de cobranças suspeitas/escondidas com valor em R$/mês.
5. Previsão de faturas futuras (próximos 6 a 12 meses, a calibrar) por parcelas, somando cartões.
6. Simulador de nova compra parcelada (impacto por mês e por cartão).
7. Texto pronto para cancelar/contestar (modelo copiável).
8. Alerta de risco de rotativo, em linguagem informativa.
9. Lembrete por e-mail quando a próxima fatura fechar.
10. Privacidade: consentimento, exclusão do arquivo original após processar, exclusão de conta e dados.

### Fora do MVP (explicitamente)
- Open Finance e qualquer conexão com banco.
- Upload de print/foto e OCR (fase 2, depende do piloto).
- Extrato de conta corrente e Pix (dados de terceiros em volume; só fatura de cartão).
- Chat livre "converse com a fatura" (não diferencia, os bancos já têm).
- Orçamento, metas, categorização completa de gastos, educação financeira.
- Cancelamento ou negociação automatizados em nome do usuário (só texto pronto).
- Recomendação de produtos de crédito, score, portabilidade ou qualquer coisa que pareça consultoria de crédito.
- App nativo, push, login social complexo, multiusuário/família.
- Cobrança de pagamento in-app e plano pago funcional (ver seção 8: no MVP, validar disposição de pagar).
- Faturas de emissores além dos validados no piloto; outros países.

## 3. User stories e critérios de aceite

Prioridade MoSCoW. Convenção: DADO / QUANDO / ENTÃO.

### US-01 Upload e extração da fatura (Must)
Como usuária, quero enviar o PDF da minha fatura para ver os lançamentos extraídos.
- DADO um PDF de fatura de emissor suportado, QUANDO eu o envio, ENTÃO vejo a lista de lançamentos (data, descrição, valor, parcela x/y quando houver) e os totais da fatura.
- DADO que o total extraído difere do total impresso na fatura, QUANDO o processamento termina, ENTÃO o app avisa a divergência e mostra quais linhas podem estar erradas.
- DADO um PDF de emissor não suportado ou ilegível, QUANDO envio, ENTÃO recebo mensagem clara, sem resultados parciais enganosos, e opção de registrar o emissor como pedido.
- DADO um PDF protegido por senha, QUANDO envio, ENTÃO o app pede a senha e não a armazena.
- DADO que o processamento terminou (sucesso ou falha), QUANDO conferido, ENTÃO o PDF original não está mais armazenado.

### US-02 Revisão e correção dos dados (Must)
Como usuária, quero corrigir erros de leitura para confiar nos resultados.
- DADO um lançamento extraído, QUANDO edito valor, parcela ou descrição, ENTÃO previsão e detecções são recalculadas.
- DADO um lançamento com baixa confiança de leitura, QUANDO vejo a lista, ENTÃO ele aparece sinalizado para conferência.

### US-03 Decodificação de descritores (Must)
Como usuária, quero entender o que cada cobrança obscura significa.
- DADO um lançamento com descritor obscuro, QUANDO abro o item, ENTÃO vejo o comerciante provável, a explicação em linguagem simples e o grau de confiança.
- DADO que o app não tem certeza, QUANDO exibe, ENTÃO diz "não identificado" em vez de inventar, e oferece marcar como "reconheço" ou "não reconheço".

### US-04 Cobranças suspeitas e escondidas (Must)
Como usuária, quero ver quanto pago por assinaturas, tarifas e encargos, por mês.
- DADO uma fatura com assinaturas, anuidade, tarifa, seguro, IOF ou juros/rotativo, QUANDO o processamento termina, ENTÃO vejo um painel com cada item, categoria e valor em R$/mês e o total mensal.
- DADO um mesmo comerciante em 2 ou mais faturas enviadas com valor maior no mais recente, QUANDO exibo, ENTÃO o item aparece como "aumento de preço" com o valor anterior e o atual. Com apenas 1 fatura, esse tipo não é afirmado.
- DADO um item sinalizado, QUANDO uso "reconheço, ignorar", ENTÃO ele sai do total de suspeitas e não reaparece.
- DADO qualquer detecção, QUANDO exibida, ENTÃO o texto usa "possível" e mostra o motivo da detecção.

### US-05 Previsão de faturas futuras (Must)
Como usuária, quero ver quanto já está comprometido nos próximos meses somando meus cartões.
- DADO faturas com parcelas "x/y", QUANDO abro a previsão, ENTÃO vejo, mês a mês, o valor das parcelas restantes por cartão e o total.
- DADO que a previsão inclui só parcelas conhecidas, QUANDO exibida, ENTÃO o app deixa claro que não inclui novas compras, assinaturas futuras estimadas apenas se rotuladas como "recorrentes".
- DADO um cartão cuja fatura mais recente enviada é antiga (mais de 1 ciclo, a calibrar), QUANDO exibo, ENTÃO aviso que os dados desse cartão podem estar desatualizados.

### US-06 Simulador de compra parcelada (Must)
Como usuária, quero simular uma compra parcelada antes de fazê-la.
- DADO que informo valor, número de parcelas, cartão e (opcional) juros, QUANDO simulo, ENTÃO vejo a previsão mês a mês com e sem a compra, e o aumento por mês.
- DADO que não informo juros, QUANDO simulo, ENTÃO assume sem juros e deixa isso explícito.
- DADO o resultado, QUANDO exibido, ENTÃO não há recomendação de "compre/não compre", apenas o impacto.

### US-07 Texto para cancelar/contestar (Should)
Como usuária, quero um texto pronto para pedir cancelamento ou contestar uma cobrança.
- DADO um item sinalizado, QUANDO escolho "cancelar" ou "contestar", ENTÃO recebo texto em português com data, valor, descritor e pedido claro, para copiar.
- DADO que o canal oficial do comerciante é desconhecido, QUANDO gero o texto, ENTÃO o app não inventa contato; orienta usar o canal do emissor do cartão ou o do comerciante.

### US-08 Alerta de risco de rotativo (Should)
Como usuária, quero ser avisada se a previsão indica risco de não conseguir pagar a fatura total.
- DADO que a fatura contém juros de rotativo ou pagamento parcial, QUANDO exibo o resumo, ENTÃO aparece um alerta informativo com o valor de juros cobrados.
- DADO que informo minha renda ou limite mensal disponível para fatura (opcional), QUANDO a previsão de um mês o excede, ENTÃO aparece o alerta nesse mês.
- DADO qualquer alerta, QUANDO exibido, ENTÃO texto informativo, sem oferta, sem recomendação de produto de crédito e com aviso de que não é consultoria financeira.

### US-09 Histórico entre uploads e retenção de dados derivados (Should)
Como usuária, quero que as faturas anteriores sejam lembradas para comparar.
- DADO que enviei faturas de meses diferentes, QUANDO abro o histórico, ENTÃO vejo os totais por mês e por cartão, e a evolução das cobranças recorrentes.
- DADO que envio a mesma fatura duas vezes, QUANDO o sistema detecta duplicidade, ENTÃO não conta duas vezes.

### US-10 Lembrete de nova fatura (Should)
- DADO que informei o dia de fechamento (ou o app o extraiu) e aceitei lembretes, QUANDO a fatura fecha, ENTÃO recebo e-mail convidando a enviar a nova fatura, com um número da previsão no corpo.
- DADO que cancelo o lembrete, QUANDO chega a data, ENTÃO nada é enviado.

### US-11 Conta, consentimento e exclusão (Must)
- DADO que sou nova usuária, QUANDO vou ao primeiro upload, ENTÃO vejo, em linguagem simples, o que é processado, por quanto tempo é guardado e posso aceitar de forma específica e separada dos lembretes.
- DADO que peço excluir meus dados, QUANDO confirmo, ENTÃO todos os dados derivados e a conta são apagados em até prazo definido (ver seção 4) e recebo confirmação.
- DADO que quero usar sem cadastro, QUANDO uso o modo sem conta, ENTÃO os dados ficam só na sessão e são descartados ao fechar (a decidir, ver seção 9).

### US-12 Compartilhar resultado (Could)
- DADO a previsão ou o painel de cobranças, QUANDO compartilho, ENTÃO é gerada uma imagem sem dados que identifiquem a pessoa (nome, final do cartão, comerciantes opcionais).

### US-13 Pedido de emissor (Could)
- DADO emissor não suportado, QUANDO registro o pedido, ENTÃO o app contabiliza a demanda e pode me avisar por e-mail.

## 4. Requisitos não funcionais

### Privacidade e LGPD
Não há fonte primária da LGPD nem posição da ANPD na pesquisa; os itens abaixo são requisitos de produto e devem passar por revisão jurídica antes do lançamento.
- **Consentimento**: específico, informado, registrado (data, versão do texto), separado de marketing e lembretes. Texto em linguagem simples.
- **Minimização e base legal**: coletar só o necessário (lançamentos, parcelas, totais, datas). Nome completo, CPF, endereço e número completo do cartão são descartados ou mascarados na extração; guardar apenas os 4 últimos dígitos e o emissor.
- **Retenção**: PDF original apagado imediatamente após o processamento (alvo: em minutos; nunca mantido em log, cache ou backup). Dados derivados mantidos enquanto a conta existir, com exclusão pelo usuário a qualquer momento. Inatividade prolongada leva a aviso e exclusão (prazo a definir).
- **Exclusão**: autoatendimento, efetiva em prazo curto e definido (**[meta proposta]** até 7 dias incluindo backups), com confirmação.
- **Dados de terceiros**: faturas podem trazer nomes de pessoas (Pix/transferências, adicionais). Não enriquecer nem cruzar esses dados; não enviar nomes de pessoas físicas a provedores externos quando evitável; mascarar antes de qualquer chamada a modelo de IA.
- **Provedores de IA/OCR**: usar apenas com contrato que proíba treino com os dados e retenção; informar o uso na política de privacidade. Validar com jurídico a transferência internacional.
- **Encarregado (DPO) e canal do titular**: definir e divulgar.
- **Transparência**: página "o que fazemos com sua fatura" que cumpra o que o marketing promete.

### Segurança
- Tráfego em TLS; dados derivados criptografados em repouso; segredos fora do código.
- Upload processado em área isolada e temporária, com remoção garantida mesmo em falha (rotina de limpeza verificável).
- Autenticação por link mágico ou e-mail+senha com limite de tentativas; sessões com expiração.
- Logs sem conteúdo de fatura nem dados pessoais.
- Validação do arquivo (tipo, tamanho, PDF malicioso); limite de tamanho e taxa por usuário.
- Plano de resposta a incidente e comunicação ao titular/ANPD.

### Desempenho
- Tempo de processamento de uma fatura (upload até resultado): **[meta proposta]** p50 até 20 s e p95 até 60 s, com indicador de progresso. Meta a revisar no piloto, dependente de OCR/LLM.
- Resultado mostrado em etapas (lançamentos primeiro, análises depois) se necessário.
- Previsão e simulador recalculam em menos de 1 s no cliente ou servidor.
- Página inicial leve em rede 4G; mobile-first.

### Precisão do parsing (metas mensuráveis, a confirmar no piloto)
Medição em conjunto de faturas reais anonimizadas, por emissor, com gabarito manual.
- Total da fatura extraído igual ao impresso: **[meta proposta]** 98% das faturas dos emissores suportados.
- Lançamentos corretos (data, valor, descrição): **[meta proposta]** 97% das linhas.
- Parcelas "x/y" identificadas corretamente: **[meta proposta]** 95%, métrica crítica por alimentar a previsão.
- Detecção de cobranças suspeitas: priorizar precisão sobre recall; **[meta proposta]** 90% de acerto nos itens exibidos como "possível cobrança" (o usuário confirma ou ignora).
- Critério de entrada de um emissor no MVP: atingir as metas acima. Caso contrário, não é listado como suportado.
- Regressão: suíte automática com as faturas do piloto a cada mudança de parser, pois layouts mudam.

### Acessibilidade
- Meta WCAG 2.1 AA: contraste, foco visível, navegação por teclado, rótulos para leitores de tela, alvos de toque adequados.
- Valores e gráficos com alternativa textual (tabela), sem depender só de cor.
- Linguagem simples; textos explicativos sem jargão bancário.

## 5. Estratégia de retenção
Risco da pesquisa: o usuário só volta com fatura nova. Estratégia enxuta para o MVP:
1. **Lembrete no fechamento da fatura** por e-mail, com gancho concreto ("sua previsão de março mudou, envie a fatura nova").
2. **Histórico entre uploads**: a previsão e o painel de cobranças melhoram a cada fatura (aumento de preço só é detectável com 2 ou mais faturas). Mostrar esse ganho: "envie a próxima para ver se algo subiu".
3. **Cobertura de vários cartões**: cada cartão adicionado aumenta o valor da previsão e cria novo motivo de volta.
4. **Simulador como motivo de uso fora do ciclo**: antes de uma compra grande, o usuário volta sem fatura nova.
5. **Resumo mensal por e-mail** com a previsão e novos itens suspeitos (fase 1.5, se o lembrete funcionar).
- Medir: retorno com segunda fatura em 45 dias, abertura/clique do lembrete, uso do simulador.
- Fica para depois, se necessário: print/foto (menos atrito), Open Finance (retenção real, mas contraria o posicionamento de privacidade).

## 6. Hipóteses e métricas de sucesso

| # | Hipótese | Métrica | Meta |
|---|---|---|---|
| H1 | Usuários multi-cartão concluem o upload | % de visitantes que enviam uma fatura; % de uploads que geram resultado | A definir após o piloto/primeiros 50 usuários |
| H2 | A previsão por parcelas é valiosa | % que abre a previsão; % que usa o simulador; NPS/pergunta "isso mudou sua decisão?" | A definir; referência inicial interna |
| H3 | Cobranças encontradas geram ação | % de usuários com ao menos 1 item sinalizado; % que gera texto de cancelar/contestar; R$/mês identificado | A definir |
| H4 | Usuários confiam o suficiente para voltar | % que envia 2ª fatura em até 45 dias | A definir; é a métrica central do MVP |
| H5 | Parsing é viável em escala | Metas da seção 4 por emissor | Metas da seção 4 |
| H6 | Há disposição de pagar | % que clica no plano pago ou entra na lista de espera (teste de preço fake door) | A definir |
| H7 | Privacidade é argumento | % que cita privacidade/uso sem conectar banco nas entrevistas; conversão com e sem a mensagem (teste A/B) | Qualitativo no início |

Métrica norte do MVP: usuários que enviam uma segunda fatura (retorno). Métricas de ação: valor em R$/mês de cobranças apontadas e confirmadas pelo usuário. Metas numéricas de funil serão fixadas após as primeiras 30 a 50 sessões, sem referência externa por falta de dado de mercado confiável.

Critérios de decisão (a confirmar): se o parsing não atingir meta em pelo menos 3 emissores no piloto, rever o escopo (print/OCR ou reduzir emissores); se H4 for fraco mesmo com a previsão funcionando, rever a premissa de produto de upload.

## 7. Plano de validação

### Antes do desenvolvimento (1 a 2 semanas)
1. **Piloto de parsing**: 4 a 5 emissores (sugestão: Nubank, Itaú, Bradesco, Santander, C6 ou Inter; ajustar ao que os entrevistados usam), 10 a 20 faturas anonimizadas por emissor quando possível, medição contra as metas da seção 4. Registrar variações de layout.
2. **Teste prático dos concorrentes** (a pesquisa só confirmou por buscas): C6 (converse com a fatura), Itaú (ia.i), Nubank (gerenciador de assinaturas), Mobills e Organizze. Verificar: decodificam descritores? mostram parcelas futuras somadas? importam PDF? simulam compra parcelada? Atualizar a tabela de lacunas e verificar preços atuais de Mobills e Organizze.
3. **Entrevistas** com 8 a 12 pessoas do perfil (2+ cartões, parcelam muito): como controlam hoje, se confiariam em enviar PDF, o que já descobriram de cobrança indevida, reação ao protótipo. Pedir uma fatura real (com consentimento) para teste.
4. **Protótipo de baixa fidelidade** (Figma ou planilha) da previsão e do painel de cobranças, para testar valor antes do código.
5. **Revisão jurídica** da política de privacidade, retenção, uso de provedor de IA e dados de terceiros.

### Durante o desenvolvimento
- Fatias curtas: primeiro 1 emissor ponta a ponta (upload, parsing, previsão), depois os demais.
- Beta fechado com 20 a 50 usuários das entrevistas, com acompanhamento qualitativo.
- Teste de fake door do plano pago e de mensagem de privacidade na landing.
- Medir semanalmente as métricas da seção 6; decidir ao fim do beta entre seguir, ajustar ou parar.

## 8. Monetização (hipótese, a validar com H6)

| Grátis | Pago (hipótese) |
|---|---|
| Upload de 1 fatura por mês ou 1 cartão (limite a definir) | Vários cartões e uploads ilimitados |
| Decodificação de descritores | Previsão multi-cartão de longo prazo (ex.: 12 meses) |
| Painel de cobranças suspeitas (total em R$/mês) | Histórico e detecção de aumento de preço entre meses |
| Previsão de 3 meses de 1 cartão | Simulador completo, textos de cancelar/contestar ilimitados |
| Simulador limitado (poucas simulações) | Lembretes e resumo mensal |

- Lógica: o grátis mostra valor ("achamos R$ X/mês de cobranças"); o pago é a visão multi-cartão e contínua, que é o diferencial.
- Preço: não definir agora. Pesquisa de preços dos concorrentes está incompleta e conflitante (Mobills e Organizze). Testar faixas no fake door e nas entrevistas.
- Alternativas a avaliar depois: pagamento único por "auditoria" da fatura; assinatura anual. Evitar comissão de produtos de crédito por conflito com o posicionamento e risco de parecer consultoria.
- No MVP não há cobrança real: apenas medir intenção.

## 9. Questões em aberto para o usuário decidir
1. **Emissores do MVP**: quais 4 a 5 priorizar? Baseia-se nos cartões que você e os entrevistados usam.
2. **Cadastro**: exigir conta desde o início ou permitir modo sem conta (dados só na sessão)? O modo sem conta reduz atrito e risco, mas enfraquece retenção e lembretes.
3. **Retenção de dados derivados**: guardar lançamentos e histórico (necessário para previsão e aumento de preço) ou só agregados? Qual prazo de inatividade para exclusão?
4. **Uso de IA/LLM**: qual provedor, onde mascarar dados e aceitar transferência internacional? Impacta LGPD e custo por fatura.
5. **Metas de precisão e desempenho** da seção 4: aceitar como propostas ou ajustar após o piloto?
6. **Meta de sucesso numérica** (usuários, retorno, conversão): quer fixar antes do beta ou após as primeiras sessões?
7. **Canal de lembrete**: e-mail apenas no MVP ou também WhatsApp (custo e consentimento extra)?
8. **Print/foto**: entra na fase 2 ou antecipar se o PDF tiver muita fricção (usuários no celular nem sempre têm o PDF)?
9. **Monetização**: manter freemium como hipótese ou testar cobrança direta por auditoria? Faixa de preço para testar?
10. **Posicionamento jurídico**: aceitar contratar revisão jurídica (LGPD e não ser consultoria de crédito) antes do beta?
11. **Nome e marca**: "explainmystatement" é provisório ou definitivo para o mercado brasileiro (nome em inglês)?
12. **Equipe e prazo**: tamanho da equipe e janela desejada para o beta, para dimensionar o roadmap.

## 10. Roadmap priorizado

| Fase | Conteúdo | Prioridade |
|---|---|---|
| 0. Validação (1 a 2 semanas) | Piloto de parsing, teste de concorrentes, entrevistas, protótipo, revisão jurídica | Must |
| 1. MVP | US-01 a US-06 e US-11 (Must), depois US-07 a US-10 (Should) | Must/Should |
| 1.5 | Resumo mensal por e-mail, compartilhar resultado (US-12), pedido de emissor (US-13), fake door de plano pago | Could |
| 2 | Print/foto com OCR, mais emissores, plano pago real, chat limitado se houver demanda | Depende de H1 a H6 |
| 3 | Avaliar Open Finance opcional, extrato de conta, parcerias | Depende de retenção e de dados |

Ordem de implementação sugerida dentro do MVP: US-01 e US-02, US-05 (previsão), US-03 e US-04, US-06, US-11, US-07, US-08, US-10, US-09. Lógica: a previsão é o diferencial mais forte da pesquisa e deve chegar primeiro ao usuário.

## 11. Riscos conhecidos e mitigações
- **Parsing por emissor e mudança de layout**: piloto, critério de entrada por emissor, suíte de regressão, correção manual (US-02).
- **Retenção fraca**: seção 5; métrica de segunda fatura como decisão de continuidade.
- **Bancos copiam a explicação**: apostar na visão cross-banco, previsão multi-cartão e cobranças escondidas, menos copiáveis (inferência da pesquisa); validar testando C6 e Itaú na prática.
- **Parecer de consultoria de crédito**: linguagem informativa, sem recomendação, sem ofertas, revisão jurídica.
- **Confiança em enviar dados financeiros**: privacidade explícita e verificável, exclusão do original, sem conexão com banco.
- **Lacuna de mercado não confirmada**: não aparecer na busca não prova inexistência; teste prático antes de afirmar o diferencial publicamente.
